package org.openstreetmap.josm.plugins.chainpoi;

import java.util.List;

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
 */
public final class AddressGeocoder {

    /** Насколько точно адрес найден в OSM. */
    public enum Confidence {
        /** Есть объект с этим адресом (дом, здание, адресная точка). */
        EXACT,
        /** Номер дома вычислен по addr:interpolation между соседними домами. */
        INTERPOLATED,
        /** Точный дом не найден, но есть его строение/корпус («133/1 с2»). */
        APPROXIMATE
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

        /** «дом 12» или «интерполяция 10–14». */
        public String label() {
            switch (confidence) {
                case EXACT:
                    return "точный адрес";
                case INTERPOLATED:
                case APPROXIMATE:
                    return detail;
                default:
                    return "";
            }
        }
    }

    private AddressGeocoder() {
    }

    /**
     * Ищет адрес: сначала точное совпадение улицы и дома, затем
     * интерполяцию по addr:interpolation.
     *
     * @return {@code null}, если адрес в слое не найден
     */
    public static Guess locate(AddressTags target, DataSet ds) {
        if (target == null || target.street == null || target.housenumber == null || ds == null) {
            return null;
        }
        Guess exact = exact(target, ds);
        if (exact != null) {
            return exact;
        }
        Guess interpolated = interpolated(target, ds);
        if (interpolated != null) {
            return interpolated;
        }
        return approximate(target, ds);
    }

    /**
     * Точного дома нет, но есть его строение: «133/1 с2» для «133/1».
     * Это только подсказка, для сверки такой дом не считается тем же адресом.
     */
    private static Guess approximate(AddressTags target, DataSet ds) {
        String base = Matcher.normHouse(target.housenumber);
        if (base.isEmpty()) {
            return null;
        }
        OsmPrimitive best = null;
        String bestHouse = null;
        for (Node n : ds.getNodes()) {
            String h = similarHouse(n, target, base);
            if (h != null && (bestHouse == null || h.length() < bestHouse.length())) {
                best = n;
                bestHouse = h;
            }
        }
        for (Way w : ds.getWays()) {
            String h = similarHouse(w, target, base);
            if (h != null && (bestHouse == null || h.length() < bestHouse.length())) {
                best = w;
                bestHouse = h;
            }
        }
        if (best == null) {
            return null;
        }
        LatLon c = best instanceof Node
                ? ((Node) best).getCoor() : center((Way) best);
        if (c == null) {
            return null;
        }
        return new Guess(c, Confidence.APPROXIMATE, best,
                "дом " + base + " (" + best.get("addr:housenumber") + ")");
    }

    private static String similarHouse(OsmPrimitive p, AddressTags target, String base) {
        if (!usable(p)) {
            return null;
        }
        String street = p.get("addr:street");
        String house = p.get("addr:housenumber");
        if (street == null || house == null || !Matcher.sameStreet(street, target.street)) {
            return null;
        }
        String h = Matcher.normHouse(house);
        if (h.length() <= base.length() || !h.startsWith(base)
                || Character.isDigit(h.charAt(base.length()))) {
            return null;
        }
        return h;
    }

    private static Guess exact(AddressTags target, DataSet ds) {
        for (Node n : ds.getNodes()) {
            if (!usable(n)) {
                continue;
            }
            if (sameAddress(n, target)) {
                return new Guess(n.getCoor(), Confidence.EXACT, n, "точный адрес");
            }
        }
        for (Way w : ds.getWays()) {
            if (!usable(w)) {
                continue;
            }
            if (sameAddress(w, target)) {
                LatLon c = center(w);
                if (c != null) {
                    return new Guess(c, Confidence.EXACT, w, "точный адрес");
                }
            }
        }
        return null;
    }

    private static Guess interpolated(AddressTags target, DataSet ds) {
        Integer house = houseNumber(target.housenumber);
        if (house == null) {
            return null;
        }
        for (Way w : ds.getWays()) {
            if (!usable(w) || !w.hasKey("addr:interpolation") || w.getNodes().size() < 2) {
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
            if (point == null) {
                continue;
            }
            return new Guess(point, Confidence.INTERPOLATED, w,
                    "интерполяция " + min + "–" + max);
        }
        return null;
    }

    private static boolean sameAddress(OsmPrimitive p, AddressTags target) {
        String street = p.get("addr:street");
        String house = p.get("addr:housenumber");
        if (street == null || house == null) {
            return false;
        }
        return Matcher.sameStreet(street, target.street)
                && Matcher.normHouse(house).equals(Matcher.normHouse(target.housenumber));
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
