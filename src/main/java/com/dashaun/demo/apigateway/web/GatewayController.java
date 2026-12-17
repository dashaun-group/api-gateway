package com.dashaun.demo.apigateway.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.info.InfoEndpoint;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

@RestController
public class GatewayController {

    private static final DateTimeFormatter DISPLAY_FORMAT =
            DateTimeFormatter.ofPattern("h:mma 'on' MMMM d, yyyy", Locale.US);

    private static final String SELF = "api-gateway";

    private static final String READY_TIME = "application.ready.time";

    private static final String MEMORY_USED = "jvm.memory.used";

    private final WebClient discoveryClient;
    private final ObjectMapper objectMapper = new JsonMapper();
    private final List<String> serviceNames;
    private final ZoneId zone;
    private final ObjectProvider<InfoEndpoint> infoEndpoint;
    private final MeterRegistry meterRegistry;

    public GatewayController(@LoadBalanced WebClient.Builder webClientBuilder,
                             @Value("${gateway.services}") String services,
                             @Value("${demo.timezone:America/Chicago}") String displayZone,
                             ObjectProvider<InfoEndpoint> infoEndpoint,
                             MeterRegistry meterRegistry) {
        this.discoveryClient = webClientBuilder.build();
        this.serviceNames = Arrays.asList(services.split(","));
        this.zone = ZoneId.of(displayZone);
        this.infoEndpoint = infoEndpoint;
        this.meterRegistry = meterRegistry;
    }

    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    public Mono<String> landingPage() {
        List<Mono<String[]>> rows = new ArrayList<>();
        rows.add(Mono.fromCallable(this::selfInfo).onErrorReturn(down(SELF)));
        for (String name : serviceNames) {
            rows.add(fetchInfo(name.trim()));
        }
        return Flux.fromIterable(rows)
                .flatMap(row -> row)
                .collectSortedList(Comparator.comparing(row -> row[0]))
                .map(this::render);
    }

    /**
     * A service row: /actuator/info for versions and start time, plus two standard
     * Actuator metrics for how long startup took and how much memory the JVM uses.
     * A service that does not expose the metrics endpoint still shows as UP, with "-".
     */
    private Mono<String[]> fetchInfo(String name) {
        Mono<String> info = get(name, "/actuator/info");
        Mono<String> ready = get(name, "/actuator/metrics/" + READY_TIME).onErrorReturn("");
        Mono<String> memory = get(name, "/actuator/metrics/" + MEMORY_USED).onErrorReturn("");
        return Mono.zip(info, ready, memory)
                .map(parts -> parseInfo(name, parts.getT1(), metricValue(parts.getT2()),
                        metricValue(parts.getT3())))
                .onErrorReturn(down(name));
    }

    private Mono<String> get(String name, String path) {
        return discoveryClient.get()
                .uri("lb://" + name + path)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(5));
    }

    /** The gateway's own row, read in-process instead of over the network. */
    private String[] selfInfo() throws Exception {
        InfoEndpoint endpoint = infoEndpoint.getIfAvailable();
        String info = endpoint == null ? "{}" : objectMapper.writeValueAsString(endpoint.info());
        TimeGauge readyGauge = meterRegistry.find(READY_TIME).timeGauge();
        double readySeconds = readyGauge == null ? Double.NaN : readyGauge.value(TimeUnit.SECONDS);
        double memoryBytes = 0;
        boolean anyMemory = false;
        for (Gauge gauge : meterRegistry.find(MEMORY_USED).gauges()) {
            memoryBytes += gauge.value();
            anyMemory = true;
        }
        return parseInfo(SELF, info, readySeconds, anyMemory ? memoryBytes : Double.NaN);
    }

    private String[] parseInfo(String name, String body, double readySeconds, double memoryBytes) {
        try {
            JsonNode info = objectMapper.readTree(body);
            String uptimeSeconds = info.at("/startup/uptimeSeconds").asString("-");
            return new String[]{
                    name,
                    "UP",
                    info.at("/spring/boot/version").asString("unknown"),
                    info.at("/java/version").asString("unknown"),
                    Double.isNaN(readySeconds) ? "-" : String.format(Locale.US, "%.1fs", readySeconds),
                    Double.isNaN(memoryBytes) ? "-"
                            : String.format(Locale.US, "%d MB", Math.round(memoryBytes / (1024 * 1024))),
                    info.at("/startup/startedAt").asString("unknown"),
                    uptimeSeconds.equals("-") ? "-" : uptimeSeconds + "s"};
        } catch (Exception e) {
            return down(name);
        }
    }

    /**
     * The VALUE measurement of an /actuator/metrics/{name} response, summed across all
     * tags (for jvm.memory.used that is heap plus non-heap), or NaN if it is missing.
     */
    private double metricValue(String body) {
        if (body == null || body.isEmpty()) {
            return Double.NaN;
        }
        try {
            for (JsonNode measurement : objectMapper.readTree(body).path("measurements")) {
                if ("VALUE".equals(measurement.path("statistic").asString())) {
                    return measurement.path("value").asDouble(Double.NaN);
                }
            }
        } catch (Exception e) {
            // fall through: show "-" rather than marking the service down
        }
        return Double.NaN;
    }

    private static String[] down(String name) {
        return new String[]{name, "DOWN", "-", "-", "-", "-", "-", "-"};
    }

    private String render(List<String[]> rows) {
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">");
        html.append("<meta http-equiv=\"refresh\" content=\"10\">");
        html.append("<title>Insurance Platform</title><style>");
        html.append("body{font-family:-apple-system,Helvetica,Arial,sans-serif;background:#111827;color:#e5e7eb;margin:0;padding:40px;}");
        html.append("h1{font-weight:600;margin:0 0 8px;} p.sub{color:#9ca3af;margin:0 0 32px;}");
        html.append("table{border-collapse:collapse;width:100%;max-width:1240px;}");
        html.append("th{color:#9ca3af;text-transform:uppercase;font-size:12px;letter-spacing:.08em;text-align:left;padding:10px 16px;border-bottom:1px solid #374151;}");
        html.append("td{padding:14px 16px;border-bottom:1px solid #1f2937;}");
        html.append("td.num{font-variant-numeric:tabular-nums;}");
        html.append("code{background:#1f2937;padding:2px 8px;border-radius:6px;font-size:13px;}");
        html.append(".up{color:#4ade80;font-weight:600;} .down{color:#f87171;font-weight:600;}");
        html.append(".footer{color:#6b7280;font-size:13px;margin-top:24px;}</style></head><body>");
        html.append("<h1>Insurance Platform</h1>");
        html.append("<p class=\"sub\">The gateway and every service it discovers through Eureka. Startup is how long Spring Boot took to become ready; memory is JVM heap plus non-heap in use. This page refreshes every 10 seconds.</p>");
        html.append("<table><tr><th>Service</th><th>Status</th><th>Spring Boot</th><th>Java</th><th>Startup</th><th>Memory</th><th>Started At</th><th>Uptime</th></tr>");
        for (String[] row : rows) {
            boolean up = "UP".equals(row[1]);
            html.append("<tr><td><code>").append(escape(row[0])).append("</code></td>");
            html.append("<td class=\"").append(up ? "up" : "down").append("\">").append(escape(row[1])).append("</td>");
            html.append("<td>").append(escape(row[2])).append("</td>");
            html.append("<td>").append(escape(row[3])).append("</td>");
            html.append("<td class=\"num\">").append(escape(row[4])).append("</td>");
            html.append("<td class=\"num\">").append(escape(row[5])).append("</td>");
            html.append("<td>").append(escape(row[6])).append("</td>");
            html.append("<td class=\"num\">").append(escape(row[7])).append("</td></tr>");
        }
        html.append("</table>");
        html.append("<p class=\"footer\">Gateway refreshed at ")
                .append(DISPLAY_FORMAT.format(ZonedDateTime.now(zone))).append(" (local demo time)</p>");
        html.append("</body></html>");
        return html.toString();
    }

    private String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
