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
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;

import org.openstreetmap.josm.data.Bounds;

/**
 * «Ростикс» (Rostic's): официальный список ресторанов.
 *
 * <p>API сайта отдаёт все рестораны России одним ответом (около 1,4 тыс.
 * точек, 6 МБ) вместе с адресами, координатами и часами работы. Запрос —
 * POST без тела; параметр requestId нужен только для логов сайта.
 */
public final class RostiksProvider implements ChainProvider {

    private static final String URL = "https://rostics.ru/api/store/getRestaurants";
    private static final String CACHE_PREFIX = "chainpoi-rostics";
    private static final String CACHE_NAME = CACHE_PREFIX + ".json";
    private static final long TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final String CHAIN_ID = "rostics";
    private static final String CHAIN = "Ростикс";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private volatile boolean allowDownload;
    private volatile Consumer<String> progress = s -> { };

    @Override
    public String id() {
        return CHAIN_ID;
    }

    @Override
    public String name() {
        return CHAIN;
    }

    public void setAllowDownload(boolean allow) {
        this.allowDownload = allow;
    }

    public void setProgress(Consumer<String> progress) {
        this.progress = progress == null ? s -> { } : progress;
    }

    public boolean hasFreshCache(Bounds bbox) {
        return AreaCache.hasFresh(CACHE_PREFIX, CACHE_NAME, bbox, TTL_MS);
    }

    @Override
    public List<Store> fetch(Bounds bbox) throws Exception {
        if (!allowDownload && !hasFreshCache(bbox)) {
            // Без разрешения не качаем 6 МБ. Исключение не даёт пометить
            // сеть проверенной, иначе все её объекты в OSM выглядели бы
            // закрывшимися.
            throw new IllegalStateException("Ростикс: загрузка отменена");
        }
        return AreaCache.fetch(CACHE_PREFIX, CACHE_NAME, CHAIN_ID, CHAIN, "fast_food",
                bbox, TTL_MS, this::download, true);
    }

    private List<Store> download() throws Exception {
        progress.accept("Ростикс: загрузка списка ресторанов");
        String url = URL + "?requestId=" + UUID.randomUUID();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(90))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) JOSM-chainpoi/0.4")
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("Ростикс: HTTP " + resp.statusCode());
        }
        List<Store> out = new ArrayList<>();
        try (JsonReader reader = Json.createReader(new StringReader(resp.body()))) {
            JsonArray items = reader.readArray();
            for (JsonValue value : items) {
                Store store = toStore(value.asJsonObject());
                if (store != null) {
                    out.add(store);
                }
            }
        }
        progress.accept("Ростикс: найдено " + out.size() + " ресторанов");
        return out;
    }

    private static Store toStore(JsonObject o) {
        try {
            String status = o.getString("status", "Open");
            if ("Closed".equalsIgnoreCase(status)) {
                return null;
            }
            JsonObject contacts = object(o, "contacts");
            if (contacts == null) {
                return null;
            }
            JsonObject coordinates = object(contacts, "coordinates");
            JsonObject geometry = coordinates == null ? null : object(coordinates, "geometry");
            JsonArray point = geometry == null ? null : array(geometry, "coordinates");
            if (point == null || point.size() != 2) {
                return null;
            }
            double lat = point.getJsonNumber(0).doubleValue();
            double lon = point.getJsonNumber(1).doubleValue();
            if (!Double.isFinite(lat) || !Double.isFinite(lon)
                    || Math.abs(lat) > 90 || Math.abs(lon) > 180
                    || (lat == 0 && lon == 0)) {
                return null;
            }
            String code = o.getString("storeId", "");
            if (code.isEmpty()) {
                code = o.getString("localStoreId", "");
            }
            String address = localized(contacts, "streetAddress");
            if (address.isEmpty()) {
                address = localized(contacts, "city");
            }
            return new Store(CHAIN_ID, CHAIN, code, address, lat, lon, "fast_food", tags());
        } catch (RuntimeException ex) {
            // битая карточка — пропускаем
            return null;
        }
    }

    private static JsonObject object(JsonObject o, String key) {
        JsonValue value = o.get(key);
        return value != null && value.getValueType() == JsonValue.ValueType.OBJECT
                ? value.asJsonObject() : null;
    }

    private static JsonArray array(JsonObject o, String key) {
        JsonValue value = o.get(key);
        return value != null && value.getValueType() == JsonValue.ValueType.ARRAY
                ? value.asJsonArray() : null;
    }

    /** Русское поле адреса; при отсутствии — английское. */
    private static String localized(JsonObject o, String key) {
        JsonObject value = object(o, key);
        if (value == null) {
            return "";
        }
        String ru = value.getString("ru", "").trim();
        return ru.isEmpty() ? value.getString("en", "").trim() : ru;
    }

    private static Map<String, String> tags() {
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("amenity", "fast_food");
        tags.put("name", "Rostic's");
        tags.put("name:ru", "Ростикс");
        tags.put("name:en", "Rostic's");
        tags.put("brand", "Rostic's");
        tags.put("brand:ru", "Ростикс");
        tags.put("brand:en", "Rostic's");
        tags.put("brand:wikidata", "Q3442874");
        tags.put("cuisine", "chicken");
        return tags;
    }
}
