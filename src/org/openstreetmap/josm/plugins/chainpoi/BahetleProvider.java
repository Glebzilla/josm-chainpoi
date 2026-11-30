package org.openstreetmap.josm.plugins.chainpoi;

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
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.openstreetmap.josm.data.Bounds;

/**
 * «Бахетле»: список магазинов с официального сайта.
 *
 * <p>Страница магазинов — обычный HTML с координатами в data-атрибутах.
 * Сеть татарстанская, магазинов немного; кэшируем один раз на неделю.
 */
public final class BahetleProvider implements ChainProvider {

    private static final String URL = "https://bahetle.com/buyers/shops";
    private static final String CACHE_PREFIX = "chainpoi-bahetle";
    private static final String CACHE_NAME = CACHE_PREFIX + ".json";
    private static final long TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final String CHAIN_ID = "bahetle";
    private static final String CHAIN = "Бахетле";

    private static final Pattern SHOP = Pattern.compile(
            "(?s)<a[^>]*href=\"/buyers/shops/\\?id=(\\d+)\"[^>]*"
            + "data-lon=\"([^\"]+)\"[^>]*data-lat=\"([^\"]+)\"[^>]*>(.*?)</a>");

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
        return AreaCache.fetch(CACHE_PREFIX, CACHE_NAME, CHAIN_ID, CHAIN, "supermarket",
                bbox, TTL_MS, this::download, true);
    }

    private List<Store> download() throws Exception {
        progress.accept("Бахетле: загрузка списка магазинов");
        HttpRequest req = HttpRequest.newBuilder(URI.create(URL))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) JOSM-chainpoi/0.3")
                .GET()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("Бахетле: HTTP " + resp.statusCode());
        }
        List<Store> out = new ArrayList<>();
        Matcher m = SHOP.matcher(resp.body());
        while (m.find()) {
            try {
                double lon = Double.parseDouble(m.group(2));
                double lat = Double.parseDouble(m.group(3));
                if (lat == 0 || lon == 0) {
                    continue;
                }
                String address = clean(m.group(4));
                if (address.isEmpty()) {
                    continue;
                }
                Map<String, String> tags = tags();
                out.add(new Store(CHAIN_ID, CHAIN, m.group(1), address, lat, lon,
                        "supermarket", tags));
            } catch (RuntimeException ignored) {
                // битая карточка — пропускаем
            }
        }
        progress.accept("Бахетле: найдено " + out.size() + " магазинов");
        return out;
    }

    private static String clean(String html) {
        String s = html.replaceAll("(?s)<[^>]+>", " ");
        s = s.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&laquo;", "«")
                .replace("&raquo;", "»");
        return s.replaceAll("\\s+", " ").trim();
    }

    private static Map<String, String> tags() {
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("shop", "supermarket");
        tags.put("name", CHAIN);
        tags.put("name:ru", CHAIN);
        tags.put("brand", CHAIN);
        tags.put("brand:ru", CHAIN);
        tags.put("brand:wikidata", "Q4079814");
        return tags;
    }
}
