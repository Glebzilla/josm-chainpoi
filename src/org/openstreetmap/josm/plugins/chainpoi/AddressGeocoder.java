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
        APPROXIMATE,
        /** Дома нет, но есть соседние номера: 10 и 20 — «где-то между ними». */
        NEIGHBOURS,
        /** Найдена только улица, домов вокруг нужного номера нет. */
        STREET
    }

    /** Найденное предполагаемое место. */
    public static final class Guess {
        public final LatLon point;
        /** Для {@link Confidence#NEIGHBOURS} — концы отрезка между домами. */
        public final LatLon from;
        public final LatLon to;
        public final Confidence confidence;
        /** Объект, по которому получено место; может быть {@code null}. */
        public final OsmPrimitive anchor;
        /** Пояснение для интерфейса. */
        public final String detail;

        Guess(LatLon point, Confidence confidence, OsmPrimitive anchor, String detail) {
            this(point, null, null, confidence, anchor, detail);
        }

        Guess(LatLon point, LatLon from, LatLon to, Confidence confidence,
              OsmPrimitive anchor, String detail) {
            this.point = point;
            this.from = from;
            this.to = to;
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

        /** «дом 12», «интерполяция 10–14», «между 10 и 20». */
        public String label() {
            switch (confidence) {
                case EXACT:
                    return "точный адрес";
                case INTERPOLATED:
                case APPROXIMATE:
                case NEIGHBOURS:
                case STREET:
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
        Guess approximate = approximate(target, ds);
        if (approximate != null) {
            return approximate;
        }
        Guess neighbours = neighbours(target, ds);
        if (neighbours != null) {
            return neighbours;
        }
        return street(target, ds);
    }

    /**
     * Дома нет, но на той же улице есть номера с обеих сторон:
     * 10 и 20 → «где-то между ними».
     */
    private static Guess neighbours(AddressTags target, DataSet ds) {
        Integer house = houseNumber(target.housenumber);
        if (house == null) {
            return null;
        }
        HousePoint lower = null;
        HousePoint upper = null;
        for (Node n : ds.getNodes()) {
            HousePoint hp = housePoint(n, target);
            if (hp == null || hp.number == house) {
                continue;
            }
            if (hp.number < house && (lower == null || hp.number > lower.number)) {
                lower = hp;
            }
            if (hp.number > house && (upper == null || hp.number < upper.number)) {
                upper = hp;
            }
        }
        for (Way w : ds.getWays()) {
            HousePoint hp = housePoint(w, target);
            if (hp == null || hp.number == house) {
                continue;
            }
            if (hp.number < house && (lower == null || hp.number > lower.number)) {
                lower = hp;
            }
            if (hp.number > house && (upper == null || hp.number < upper.number)) {
                upper = hp;
            }
        }
        if (lower == null || upper == null) {
            return null;
        }
        LatLon a = lower.point;
        LatLon b = upper.point;
        return new Guess(
                new LatLon((a.lat() + b.lat()) / 2, (a.lon() + b.lon()) / 2),
                a, b, Confidence.NEIGHBOURS, null,
                "между " + lower.number + " и " + upper.number);
    }

    /**
     * Улица в слое есть, а нужного дома нет: подсветим улицу и попросим
     * загрузить больше домов.
     */
    private static Guess street(AddressTags target, DataSet ds) {
        Way best = null;
        double bestLength = -1;
        double minLat = 90;
        double minLon = 180;
        double maxLat = -90;
        double maxLon = -180;
        for (Way w : ds.getWays()) {
            if (!usable(w) || !w.hasKey("highway") || !w.hasKey("name")
                    || !Matcher.sameStreet(w.get("name"), target.street)) {
                continue;
            }
            double len = 0;
            List<Node> nodes = w.getNodes();
            for (int i = 1; i < nodes.size(); i++) {
                len += length(nodes.get(i - 1), nodes.get(i));
            }
            if (len > bestLength) {
                bestLength = len;
                best = w;
            }
            for (Node n : nodes) {
                LatLon c = n.getCoor();
                if (c == null) {
                    continue;
                }
                minLat = Math.min(minLat, c.lat());
                maxLat = Math.max(maxLat, c.lat());
                minLon = Math.min(minLon, c.lon());
                maxLon = Math.max(maxLon, c.lon());
            }
        }
        if (best != null) {
            LatLon c = new LatLon((minLat + maxLat) / 2, (minLon + maxLon) / 2);
            return new Guess(c, Confidence.STREET, best, "улица " + target.street);
        }
        // Улицы-линии нет, но адресные точки с этой улицей есть.
        LatLon c = null;
        int count = 0;
        double lat = 0;
        double lon = 0;
        for (Node n : ds.getNodes()) {
            String s = n.get("addr:street");
            if (s != null && Matcher.sameStreet(s, target.street) && n.getCoor() != null) {
                lat += n.getCoor().lat();
                lon += n.getCoor().lon();
                count++;
            }
        }
        if (count > 0) {
            c = new LatLon(lat / count, lon / count);
            return new Guess(c, Confidence.STREET, null, "улица " + target.street);
        }
        return null;
    }

    private static final class HousePoint {
        final int number;
        final LatLon point;

        HousePoint(int number, LatLon point) {
            this.number = number;
            this.point = point;
        }
    }

    private static HousePoint housePoint(OsmPrimitive p, AddressTags target) {
        if (!usable(p)) {
            return null;
        }
        String street = p.get("addr:street");
        String house = p.get("addr:housenumber");
        if (street == null || house == null || !Matcher.sameStreet(street, target.street)) {
            return null;
        }
        Integer number = houseNumber(house);
        if (number == null) {
            return null;
        }
        LatLon c = p instanceof Node ? ((Node) p).getCoor() : center((Way) p);
        return c == null ? null : new HousePoint(number, c);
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
        // Только тот же дом со строением/корпусом; «18а» и «18/3» не подходят.
        if (AddressTags.houseMatch(house, target.housenumber) != 1) {
            return null;
        }
        return Matcher.normHouse(house);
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
