package org.openstreetmap.josm.plugins.chainpoi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Way;

/**
 * Ищет адрес в загруженном слое OSM.
 *
 * <p>Нужен сетям, у которых есть только адреса: точку нельзя поставить
 * по координатам сети, но можно показать, где она, скорее всего, находится.
 * Это именно подсказка: плагин не создаёт объект по такому месту и не
 * переносит его автоматически.
 *
 * <p>Для больших городов адреса индексируются один раз на проверку
 * ({@link #index(DataSet)}), иначе каждый магазин заново перебирал бы
 * все объекты слоя.
 */
public final class AddressGeocoder {

    /** Насколько точно адрес найден в OSM. */
    public enum Confidence {
        /** Есть объект с этим адресом (дом, здание, адресная точка). */
        EXACT,
        /** Номер дома вычислен по addr:interpolation между соседними домами. */
        INTERPOLATED,
        /** Точный дом не найден, но есть его строение/корпус («133/1 с2»). */
        APPROXIMATE,
        /** Найдена только улица, нужного дома в слое нет. */
        STREET
    }

    /** Найденное предполагаемое место. */
    public static final class Guess {
        public final LatLon point;
        public final Confidence confidence;
        /** Объект, по которому получено место; может быть {@code null}. */
        public final OsmPrimitive anchor;
        /** Пояснение для интерфейса. */
        public final String detail;

        Guess(LatLon point, Confidence confidence, OsmPrimitive anchor, String detail) {
            this.point = point;
            this.confidence = confidence;
            this.anchor = anchor;
            this.detail = detail;
        }

        /** Можно ли ставить точку по этой подсказке (дом, строение, интерполяция). */
        public boolean precise() {
            return confidence == Confidence.EXACT
                    || confidence == Confidence.INTERPOLATED
                    || confidence == Confidence.APPROXIMATE;
        }

        /** «точный адрес», «интерполяция 10–14», «улица …». */
        public String label() {
            switch (confidence) {
                case EXACT:
                    return "точный адрес";
                case INTERPOLATED:
                case APPROXIMATE:
                case STREET:
                    return detail;
                default:
                    return "";
            }
        }
    }

    /** Адреса и улицы слоя, разобранные один раз. */
    public static final class Index {
        private final Map<String, List<Entry>> byHouse = new HashMap<>();
        private final Map<String, List<Entry>> byBase = new HashMap<>();
        private final Map<String, List<Way>> highways = new HashMap<>();
        private final Map<String, Way> bestWay = new HashMap<>();
        private final Map<String, double[]> streetBox = new HashMap<>();
        /** Сумма широт, сумма долгот, количество — для центра улицы без линии. */
        private final Map<String, double[]> streetPoints = new HashMap<>();
        private final List<Way> interpolations = new ArrayList<>();
    }

    static final class Entry {
        final String house;
        final LatLon point;
        final OsmPrimitive primitive;

        Entry(String house, LatLon point, OsmPrimitive primitive) {
            this.house = house;
            this.point = point;
            this.primitive = primitive;
        }
    }

    /** Адресные объекты с этим домом (точное совпадение). */
    static List<Entry> exactEntries(Index idx, String street, String house) {
        return idx == null ? null : idx.byHouse.get(houseKey(street, hole(house)));
    }

    /** То же, но с тем же базовым домом: «18» → «18 к3». */
    static List<Entry> baseEntries(Index idx, String street, String house) {
        return idx == null ? null : idx.byBase.get(houseKey(street, baseHouse(house)));
    }

    private AddressGeocoder() {
    }

    /** Собирает адресный индекс слоя. */
    public static Index index(DataSet ds) {
        Index idx = new Index();
        if (ds == null) {
            return idx;
        }
        for (Node n : ds.getNodes()) {
            if (!usable(n)) {
                continue;
            }
            String street = n.get("addr:street");
            String house = n.get("addr:housenumber");
            LatLon c = n.getCoor();
            if (c == null) {
                continue;
            }
            if (street != null && house != null) {
                addEntry(idx, street, house, c, n);
            }
            if (street != null) {
                addStreetPoint(idx, street, c);
            }
        }
        for (Way w : ds.getWays()) {
            if (!usable(w)) {
                continue;
            }
            String street = w.get("addr:street");
            LatLon c = center(w);
            if (street != null && w.get("addr:housenumber") != null && c != null) {
                addEntry(idx, street, w.get("addr:housenumber"), c, w);
            }
            if (street != null && c != null) {
                addStreetPoint(idx, street, c);
            }
            if (w.hasKey("addr:interpolation")) {
                idx.interpolations.add(w);
            }
            String name = w.get("name");
            if (w.hasKey("highway") && name != null) {
                String key = Matcher.streetKey(name);
                idx.highways.computeIfAbsent(key, k -> new ArrayList<>()).add(w);
                double length = wayLength(w);
                Way old = idx.bestWay.get(key);
                if (old == null || length > wayLength(old)) {
                    idx.bestWay.put(key, w);
                }
                double[] box = idx.streetBox.get(key);
                if (box == null) {
                    box = new double[] {90, 180, -90, -180};
                    idx.streetBox.put(key, box);
                }
                for (Node n : w.getNodes()) {
                    LatLon p = n.getCoor();
                    if (p == null) {
                        continue;
                    }
                    box[0] = Math.min(box[0], p.lat());
                    box[1] = Math.min(box[1], p.lon());
                    box[2] = Math.max(box[2], p.lat());
                    box[3] = Math.max(box[3], p.lon());
                }
            }
        }
        return idx;
    }

    private static void addStreetPoint(Index idx, String street, LatLon point) {
        double[] sum = idx.streetPoints.computeIfAbsent(Matcher.streetKey(street),
                k -> new double[3]);
        sum[0] += point.lat();
        sum[1] += point.lon();
        sum[2]++;
    }

    private static void addEntry(Index idx, String street, String house,
                                 LatLon point, OsmPrimitive primitive) {
        Entry e = new Entry(house, point, primitive);
        idx.byHouse.computeIfAbsent(houseKey(street, hole(house)),
                k -> new ArrayList<>()).add(e);
        String base = baseHouse(house);
        if (!base.equals(hole(house))) {
            idx.byBase.computeIfAbsent(houseKey(street, base),
                    k -> new ArrayList<>()).add(e);
        }
    }

    /**
     * Ищет адрес: точный дом, интерполяцию, строение, затем улицу.
     *
     * @return {@code null}, если в слое нет ни улицы, ни дома
     */
    public static Guess locate(AddressTags target, DataSet ds) {
        return locate(target, index(ds));
    }

    /** То же, но по уже собранному индексу (для проверки сотен адресов). */
    public static Guess locate(AddressTags target, Index idx) {
        if (target == null || target.street == null
                || target.housenumber == null || idx == null) {
            return null;
        }
        Guess exact = exact(target, idx);
        if (exact != null) {
            return exact;
        }
        Guess interpolated = interpolated(target, idx);
        if (interpolated != null) {
            return interpolated;
        }
        Guess approximate = approximate(target, idx);
        if (approximate != null) {
            return approximate;
        }
        return street(target, idx);
    }

    private static Guess exact(AddressTags target, Index idx) {
        List<Entry> list = idx.byHouse.get(houseKey(target.street, hole(target.housenumber)));
        if (list == null) {
            return null;
        }
        for (Entry e : list) {
            if (AddressTags.houseMatch(e.house, target.housenumber) == 0) {
                return new Guess(e.point, Confidence.EXACT, e.primitive, "точный адрес");
            }
        }
        return null;
    }

    /**
     * Точного дома нет, но есть его строение: «133/1 с2» для «133/1».
     * Это только подсказка, для сверки такой дом не считается тем же адресом.
     */
    private static Guess approximate(AddressTags target, Index idx) {
        String base = baseHouse(target.housenumber);
        List<Entry> list = idx.byBase.get(houseKey(target.street, base));
        if (list == null) {
            return null;
        }
        Entry best = null;
        for (Entry e : list) {
            if (AddressTags.houseMatch(e.house, target.housenumber) != 1) {
                continue;
            }
            if (best == null || e.house.length() < best.house.length()) {
                best = e;
            }
        }
        if (best == null) {
            return null;
        }
        return new Guess(best.point, Confidence.APPROXIMATE, best.primitive,
                "дом " + base + " (" + best.house + ")");
    }

    private static Guess interpolated(AddressTags target, Index idx) {
        Integer house = houseNumber(target.housenumber);
        if (house == null) {
            return null;
        }
        for (Way w : idx.interpolations) {
            if (!usable(w) || w.getNodes().size() < 2) {
                continue;
            }
            List<Node> nodes = w.getNodes();
            Node first = nodes.get(0);
            Node last = nodes.get(nodes.size() - 1);
            Integer from = houseNumber(first.get("addr:housenumber"));
            Integer to = houseNumber(last.get("addr:housenumber"));
            if (from == null || to == null || from.equals(to)) {
                continue;
            }
            String street = first.get("addr:street");
            if (street == null) {
                street = last.get("addr:street");
            }
            if (street == null || !Matcher.sameStreet(street, target.street)) {
                continue;
            }
            int min = Math.min(from, to);
            int max = Math.max(from, to);
            if (house < min || house > max) {
                continue;
            }
            double fraction = (house - min) / (double) (max - min);
            LatLon point = pointAlong(w, fraction);
            if (point != null) {
                return new Guess(point, Confidence.INTERPOLATED, w,
                        "интерполяция " + min + "–" + max);
            }
        }
        return null;
    }

    /**
     * Улица в слое есть, а нужного дома нет: подсветим улицу и попросим
     * загрузить или нарисовать остальные дома.
     */
    private static Guess street(AddressTags target, Index idx) {
        String key = Matcher.streetKey(target.street);
        double[] box = idx.streetBox.get(key);
        if (box != null) {
            LatLon c = new LatLon((box[0] + box[2]) / 2, (box[1] + box[3]) / 2);
            return new Guess(c, Confidence.STREET, idx.bestWay.get(key),
                    "улица " + target.street);
        }
        double[] sum = idx.streetPoints.get(key);
        if (sum != null && sum[2] > 0) {
            return new Guess(new LatLon(sum[0] / sum[2], sum[1] / sum[2]),
                    Confidence.STREET, null, "улица " + target.street);
        }
        return null;
    }

    private static String houseKey(String street, String house) {
        return Matcher.streetKey(street) + "|" + house;
    }

    /** Как addr:housenumber сравнивается в Matcher: без пробелов и «дом». */
    static String hole(String value) {
        String t = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("\\s+", "");
        return t.replaceAll("^(дом|д)\\.?", "");
    }

    /** «18 к3» → «18», «133/1 с2» → «133/1». */
    static String baseHouse(String value) {
        String h = hole(value);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?iu)^(.*?)(к|корп|корпус|с|стр|строение)\\d*[а-яa-z]?$")
                .matcher(h);
        return m.matches() && !m.group(1).isEmpty() ? m.group(1) : h;
    }

    private static double wayLength(Way w) {
        double total = 0;
        List<Node> nodes = w.getNodes();
        for (int i = 1; i < nodes.size(); i++) {
            total += length(nodes.get(i - 1), nodes.get(i));
        }
        return total;
    }

    /** Первое число в номере дома: «12А» → 12. */
    private static Integer houseNumber(String value) {
        if (value == null) {
            return null;
        }
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("(\\d+)").matcher(value);
        if (!m.find()) {
            return null;
        }
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Точка на линии на заданной доле длины (0 — начало, 1 — конец). */
    private static LatLon pointAlong(Way w, double fraction) {
        List<Node> nodes = w.getNodes();
        if (nodes.size() < 2) {
            return null;
        }
        double total = 0;
        for (int i = 1; i < nodes.size(); i++) {
            total += length(nodes.get(i - 1), nodes.get(i));
        }
        if (total <= 0) {
            return nodes.get(0).getCoor();
        }
        double target = total * Math.max(0, Math.min(1, fraction));
        double passed = 0;
        for (int i = 1; i < nodes.size(); i++) {
            double segment = length(nodes.get(i - 1), nodes.get(i));
            if (passed + segment >= target) {
                double part = segment <= 0 ? 0 : (target - passed) / segment;
                LatLon a = nodes.get(i - 1).getCoor();
                LatLon b = nodes.get(i).getCoor();
                if (a == null || b == null) {
                    return null;
                }
                return new LatLon(
                        a.lat() + (b.lat() - a.lat()) * part,
                        a.lon() + (b.lon() - a.lon()) * part);
            }
            passed += segment;
        }
        return nodes.get(nodes.size() - 1).getCoor();
    }

    private static double length(Node a, Node b) {
        LatLon p = a.getCoor();
        LatLon q = b.getCoor();
        if (p == null || q == null) {
            return 0;
        }
        return Matcher.distance(p.lat(), p.lon(), q.lat(), q.lon());
    }

    private static LatLon center(Way w) {
        try {
            return w.getBBox().getCenter();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean usable(OsmPrimitive p) {
        return p != null && !p.isDeleted() && !p.isIncomplete();
    }
}
