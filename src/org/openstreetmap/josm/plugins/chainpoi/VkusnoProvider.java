package org.openstreetmap.josm.plugins.chainpoi;

import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;

import org.openstreetmap.josm.data.Bounds;

/**
 * «Вкусно — и точка»: официальный список ресторанов.
 *
 * <p>Один запрос отдаёт все рестораны России с адресами и координатами
 * (около 1000 точек). Для татарстанских проверок этого достаточно.
 */
public final class VkusnoProvider implements ChainProvider {

    private static final String URL = "https://vkusnoitochka.ru/api/restaurants/near";
    private static final String CACHE_PREFIX = "chainpoi-vkusno";
    private static final String CACHE_NAME = CACHE_PREFIX + ".json";
    private static final long TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final String CHAIN_ID = "vkusnoitochka";
    private static final String CHAIN = "Вкусно — и точка";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private volatile Consumer<String> progress = s -> { };

    @Override
    public String id() {
        return CHAIN_ID;
    }

    @Override
    public String name() {
        return CHAIN;
    }

    public void setProgress(Consumer<String> progress) {
        this.progress = progress == null ? s -> { } : progress;
    }

    public boolean hasFreshCache(Bounds bbox) {
        return AreaCache.hasFresh(CACHE_PREFIX, CACHE_NAME, bbox, TTL_MS);
    }

    @Override
    public List<Store> fetch(Bounds bbox) throws Exception {
        return AreaCache.fetch(CACHE_PREFIX, CACHE_NAME, CHAIN_ID, CHAIN, "fast_food",
                bbox, TTL_MS, () -> download(bbox), true);
    }

    private List<Store> download(Bounds bbox) throws Exception {
        progress.accept("Вкусно — и точка: загрузка списка ресторанов");
        double lat = (bbox.getMinLat() + bbox.getMaxLat()) / 2;
        double lon = (bbox.getMinLon() + bbox.getMaxLon()) / 2;
        String url = URL + "?lat=" + format(lat) + "&long=" + format(lon);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) JOSM-chainpoi/0.3")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("Вкусно — и точка: HTTP " + resp.statusCode());
        }
        List<Store> out = new ArrayList<>();
        try (JsonReader reader = Json.createReader(new StringReader(resp.body()))) {
            JsonArray items = reader.readArray();
            for (JsonValue value : items) {
                JsonObject o = value.asJsonObject();
                double la = o.getJsonNumber("latitude").doubleValue();
                double lo = o.getJsonNumber("longitude").doubleValue();
                if (la == 0 || lo == 0) {
                    continue;
                }
                String code = o.getString("xmlId", "");
                if (code.isEmpty()) {
                    code = String.valueOf(o.getJsonNumber("id").intValue());
                }
                String address = join(o.getString("city", ""), o.getString("street", ""),
                        o.getString("house", ""));
                Map<String, String> tags = tags();
                out.add(new Store(CHAIN_ID, CHAIN, code, address, la, lo, "fast_food", tags));
            }
        }
        progress.accept("Вкусно — и точка: найдено " + out.size() + " ресторанов");
        return out;
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(part.trim());
        }
        return sb.toString();
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    private static Map<String, String> tags() {
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("amenity", "fast_food");
        tags.put("name", CHAIN);
        tags.put("name:ru", CHAIN);
        tags.put("name:en", "Vkusno i Tochka");
        tags.put("brand", CHAIN);
        tags.put("brand:ru", CHAIN);
        tags.put("brand:en", "Vkusno i Tochka");
        tags.put("brand:wikidata", "Q112406961");
        tags.put("cuisine", "burger");
        return tags;
    }
}
