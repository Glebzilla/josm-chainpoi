package org.openstreetmap.josm.plugins.chainpoi;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.tools.Geometry;

/**
 * Адресные теги для магазина.
 *
 * <p>Берутся из здания, внутри которого стоит точка (там адрес уже проверен
 * мапперами), иначе разбираются из строки адреса сети.
 */
public final class AddressTags {

    /** Суффиксы типов улиц, как их пишут в OSM: «Расшеватская улица». */
    private static final String[][] STREET_TYPES = {
            {"ул", "улица"}, {"улица", "улица"},
            {"пр-т", "проспект"}, {"просп", "проспект"}, {"проспект", "проспект"},
            {"пер", "переулок"}, {"переулок", "переулок"},
            {"ш", "шоссе"}, {"шоссе", "шоссе"},
            {"б-р", "бульвар"}, {"бульвар", "бульвар"},
            {"наб", "набережная"}, {"набережная", "набережная"},
            {"пл", "площадь"}, {"площадь", "площадь"},
            {"проезд", "проезд"}, {"туп", "тупик"}, {"тупик", "тупик"},
    };

    private static final Pattern HOUSE = Pattern.compile("^(?:д|дом)\\.?\\s*(\\S+)$");
    private static final Pattern HOUSE_LOOSE = Pattern.compile(
            "^(?:д|дом|стр|строение|вл|владение)\\.?\\s*(\\S+)$");
    private static final Pattern HOUSE_ALONE = Pattern.compile(
            "\\d+[а-яa-z]?(?:[/-]\\d+[а-яa-z]?)?");
    private static final Pattern STREET_PREFIX = Pattern.compile(
            "(?iu)^(ул|улица|пр|пр-т|просп|проспект|ш|шоссе|б-р|бульвар|"
            + "наб|набережная|пл|площадь|пер|переулок|проезд|туп|тупик|"
            + "мкр|микрорайон)\\.?\\s+");
    /** То же, но в любом месте строки: «п. Знаменский ул. Первомайская». */
    private static final Pattern STREET_ANYWHERE = Pattern.compile(
            "(?iu)(?:^|\\s)(ул|улица|пр|пр-т|просп|проспект|ш|шоссе|б-р|бульвар|"
            + "наб|набережная|пл|площадь|пер|переулок|проезд|туп|тупик|"
            + "мкр|микрорайон)\\.?\\s+");

    public final String street;
    public final String housenumber;

    private AddressTags(String street, String housenumber) {
        this.street = street;
        this.housenumber = housenumber;
    }

    public static AddressTags derive(Store store, DataSet ds) {
        if (store != null && store.hasCoordinates()) {
            AddressTags fromBuilding = fromBuilding(store.lat, store.lon, ds);
            if (fromBuilding != null) {
                return fromBuilding;
            }
        }
        return parse(store == null ? null : store.address);
    }

    /** Адрес здания, внутри которого лежит точка. */
    private static AddressTags fromBuilding(double lat, double lon, DataSet ds) {
        if (ds == null) {
            return null;
        }
        Node probe = new Node(new LatLon(lat, lon));
        for (Way w : ds.getWays()) {
            if (w.isDeleted() || w.isIncomplete() || !w.isClosed()) {
                continue;
            }
            if (!w.hasKey("building") && !w.hasKey("building:part")) {
                continue;
            }
            if (!w.hasKey("addr:street") && !w.hasKey("addr:housenumber")) {
                continue;
            }
            try {
                if (!Geometry.nodeInsidePolygon(probe, w.getNodes())) {
                    continue;
                }
            } catch (RuntimeException e) {
                continue;
            }
            return new AddressTags(w.get("addr:street"), w.get("addr:housenumber"));
        }
        return null;
    }

    /** Разбор строки вида «Краснодарский край, ст-ца ..., ул Расшеватская, д 95». */
    static AddressTags parse(String address) {
        if (address == null || address.isEmpty()) {
            return null;
        }
        String street = null;
        String house = null;
        for (String raw : address.split(",")) {
            String part = raw.trim();
            if (part.isEmpty()) {
                continue;
            }
            String low = part.toLowerCase(Locale.ROOT);
            if (street == null) {
                for (String[] type : STREET_TYPES) {
                    String prefix = type[0];
                    if (!low.startsWith(prefix + " ") && !low.startsWith(prefix + ". ")) {
                        continue;
                    }
                    String name = part.substring(prefix.length()).trim();
                    if (name.startsWith(".")) {
                        name = name.substring(1).trim();
                    }
                    if (!name.isEmpty()) {
                        street = name + " " + type[1];
                    }
                    break;
                }
            }
            if (house == null) {
                Matcher m = HOUSE.matcher(low);
                if (m.matches()) {
                    house = m.group(1);
                } else if (low.matches("\\d+[а-яa-z]?")) {
                    house = part;
                }
            }
        }
        if (street == null && house == null) {
            return null;
        }
        return new AddressTags(street, house);
    }

    /**
     * Более свободный разбор адреса для сверки: не требует приставки «ул.».
     *
     * <p>Берёт последнюю часть с номером дома и часть перед ней как улицу:
     * {@code «Россия, Омск, 1-я Военная, 2»} → улица «1-я Военная», дом «2».
     */
    static AddressTags parseLoose(String address) {
        if (address == null || address.isEmpty()) {
            return null;
        }
        String[] parts = address.split(",");
        int houseIndex = -1;
        String house = null;
        for (int i = parts.length - 1; i >= 0; i--) {
            String h = houseNumber(parts[i].trim());
            if (h != null) {
                house = h;
                houseIndex = i;
                break;
            }
        }
        if (house == null || houseIndex < 1) {
            return null;
        }
        for (int i = houseIndex - 1; i >= 0; i--) {
            String street = streetName(parts[i].trim());
            if (street != null) {
                return new AddressTags(street, house);
            }
        }
        return null;
    }

    /** Адрес самого объекта OSM или здания, в котором стоит точка. */
    static AddressTags ofPrimitive(OsmPrimitive p, DataSet ds) {
        if (p == null) {
            return null;
        }
        AddressTags own = ofTags(p);
        if (own != null) {
            return own;
        }
        if (p instanceof Node) {
            Node node = (Node) p;
            for (Way w : node.getParentWays()) {
                if (w.isDeleted() || w.isIncomplete()) {
                    continue;
                }
                AddressTags building = ofTags(w);
                if (building != null) {
                    return building;
                }
            }
            // Аптека может стоять точкой внутри контура, не будучи его вершиной.
            if (ds != null && node.getCoor() != null) {
                for (Way w : ds.getWays()) {
                    if (w.isDeleted() || w.isIncomplete() || !w.isClosed()
                            || (!w.hasKey("building") && !w.hasKey("building:part"))) {
                        continue;
                    }
                    AddressTags building = ofTags(w);
                    if (building == null) {
                        continue;
                    }
                    try {
                        if (Geometry.nodeInsidePolygon(node, w.getNodes())) {
                            return building;
                        }
                    } catch (RuntimeException ignored) {
                        // некорректная геометрия — просто пропускаем
                    }
                }
            }
        }
        return null;
    }

    /**
     * Совпадают ли номера домов.
     *
     * @return 0 — точное совпадение, 1 — тот же дом с корпусом/строением
     *         («18» и «18 к3»), -1 — разные дома
     */
    static int houseMatch(String a, String b) {
        String na = normalizeHouse(a);
        String nb = normalizeHouse(b);
        if (na.equals(nb)) {
            return 0;
        }
        String base;
        String other;
        if (na.startsWith(nb)) {
            base = nb;
            other = na;
        } else if (nb.startsWith(na)) {
            base = na;
            other = nb;
        } else {
            return -1;
        }
        String suffix = other.substring(base.length());
        // «18к3», «18с2», «18стр1», «18корп2» — тот же дом, другое строение.
        // «18а» и «18/3» — уже другой адрес.
        return suffix.matches("(?iu)(к|корп|корпус|с|стр|строение)\\d*[а-яa-z]?")
                ? 1 : -1;
    }

    /** Как {@code addr:housenumber} сравнивается в Matcher: без пробелов и «дом». */
    private static String normalizeHouse(String s) {
        String t = s == null ? "" : s.trim().toLowerCase(Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("\\s+", "");
        return t.replaceAll("^(дом|д)\\.?", "");
    }

    private static AddressTags ofTags(OsmPrimitive p) {
        String street = p.get("addr:street");
        String house = p.get("addr:housenumber");
        if (street == null && house == null) {
            return null;
        }
        return new AddressTags(street, house);
    }

    private static String houseNumber(String part) {
        String low = part.toLowerCase(Locale.ROOT);
        Matcher m = HOUSE_LOOSE.matcher(low);
        if (m.matches()) {
            return m.group(1);
        }
        if (HOUSE_ALONE.matcher(low).matches()) {
            return part;
        }
        return null;
    }

    private static String streetName(String part) {
        String s = part.trim();
        if (s.isEmpty()) {
            return null;
        }
        String low = s.toLowerCase(Locale.ROOT);
        if (low.equals("россия") || low.equals("российская федерация")
                || low.endsWith(" область") || low.endsWith(" район")
                || low.endsWith(" край") || low.endsWith(" республика")) {
            return null;
        }
        s = STREET_PREFIX.matcher(s).replaceFirst("");
        // «п. Знаменский ул. Первомайская»: берём часть после последнего типа улицы.
        Matcher m = STREET_ANYWHERE.matcher(s);
        int cut = -1;
        while (m.find()) {
            cut = m.end();
        }
        if (cut > 0) {
            s = s.substring(cut);
        }
        return s.isEmpty() ? null : s;
    }

    /** «улица Ивана Рослого, 18» для подсказок. */
    public String display() {
        if (street == null && housenumber == null) {
            return "";
        }
        if (street == null) {
            return housenumber;
        }
        if (housenumber == null) {
            return street;
        }
        return street + ", " + housenumber;
    }

    /** Теги адреса, которых не хватает в карте тегов. */
    public void putInto(Map<String, String> tags) {
        if (street != null && !tags.containsKey("addr:street")) {
            tags.put("addr:street", street);
        }
        if (housenumber != null && !tags.containsKey("addr:housenumber")) {
            tags.put("addr:housenumber", housenumber);
        }
    }

    public static Map<String, String> emptyMap() {
        return new LinkedHashMap<>();
    }
}
