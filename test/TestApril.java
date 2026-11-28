import java.util.LinkedHashMap;
import java.util.Map;

import org.openstreetmap.josm.data.Preferences;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.plugins.chainpoi.Applier;
import org.openstreetmap.josm.plugins.chainpoi.Match;
import org.openstreetmap.josm.plugins.chainpoi.Matcher;
import org.openstreetmap.josm.plugins.chainpoi.PoiFile;
import org.openstreetmap.josm.plugins.chainpoi.Store;
import org.openstreetmap.josm.spi.preferences.Config;

/** «Апрель»: адреса без координат, поиск по адресу, интерполяция. */
public class TestApril {

    private static final double LAT = 45.0355;
    private static final double LON = 38.9753;

    public static void main(String[] args) {
        Config.setPreferencesInstance(new Preferences());

        Store store = new Store("april", "Апрель", "42",
                "г. Краснодар, ул. Северная, 510", Double.NaN, Double.NaN, "",
                tags());

        noCoordinates(store);
        exact(store);
        pharmacy(store);
        interpolation(store);
        trickyAddresses();
        nearHouse();
        betweenHouses();
        streetOnly();
        placeAtGuess();
        fromFile();
        if (args.length > 0) {
            realFile(args[0], args.length > 1 ? args[1] : null);
        }
    }

    private static void realFile(String path, String osmPath) {
        DataSet osm = new DataSet();
        if (osmPath != null) {
            try (java.io.InputStream in = java.nio.file.Files.newInputStream(
                    java.nio.file.Paths.get(osmPath))) {
                osm = org.openstreetmap.josm.io.OsmReader.parseDataSet(
                        in, org.openstreetmap.josm.gui.progress.NullProgressMonitor.INSTANCE);
                System.out.println("OSM: " + osm.getNodes().size() + " точек, "
                        + osm.getWays().size() + " линий");
            } catch (Exception e) {
                System.out.println("OSM: ошибка " + e);
            }
        }
        try {
            org.openstreetmap.josm.plugins.chainpoi.PoiFile file =
                    org.openstreetmap.josm.plugins.chainpoi.PoiFile.read(
                            java.nio.file.Paths.get(path));
            int without = 0;
            for (Store s : file.stores) {
                if (!s.hasCoordinates()) {
                    without++;
                }
            }
            System.out.println("реальный файл: chain=" + file.chainId
                    + " points=" + file.stores.size() + " без координат=" + without);
            int shown = 0;
            for (Store s : file.stores) {
                Match m = Matcher.check(s, osm);
                if (m.primitive == null && m.guess == null) {
                    continue;
                }
                System.out.println("  " + s.address + " -> " + m.status
                        + " object=" + (m.primitive == null ? "нет"
                                : org.openstreetmap.josm.plugins.chainpoi.ReviewTableModel.ref(m.primitive))
                        + " canApply=" + m.canApply()
                        + " guess=" + (m.guess == null ? "нет"
                                : m.guess.label() + " " + m.guess.point));
                if (++shown >= 15) {
                    break;
                }
            }
            System.out.println("показано совпадений: " + shown);
        } catch (Exception e) {
            System.out.println("реальный файл: ошибка " + e);
        }
    }

    private static void noCoordinates(Store store) {
        Match m = Matcher.check(store, new DataSet());
        System.out.println("пусто: " + m.status + " creatable=" + m.creatable
                + " canApply=" + m.canApply() + " guess=" + m.guess);
        for (String w : m.warnings) {
            System.out.println("  ! " + w);
        }
    }

    private static void exact(Store store) {
        DataSet ds = new DataSet();
        Node house = new Node(new LatLon(LAT, LON));
        house.put("addr:street", "Северная");
        house.put("addr:housenumber", "510");
        house.put("building", "yes");
        ds.addPrimitive(house);

        Match m = Matcher.check(store, ds);
        System.out.println("дом без аптеки: " + m.status + " canApply=" + m.canApply()
                + " guess=" + (m.guess == null ? "нет" : m.guess.label())
                + " point=" + (m.guess == null ? "-" : m.guess.point));
        for (String w : m.warnings) {
            System.out.println("  ! " + w);
        }
    }

    private static void pharmacy(Store store) {
        DataSet ds = new DataSet();
        Node p = new Node(new LatLon(LAT, LON));
        p.putAll(tags());
        p.put("addr:street", "Северная");
        p.put("addr:housenumber", "510");
        ds.addPrimitive(p);

        Match m = Matcher.check(store, ds);
        System.out.println("аптека с тем же адресом: " + m.status + " d=" + m.distance
                + " object=" + (m.primitive == null ? "нет" : "да")
                + " diffs=" + m.diffs.size());
    }

    private static void interpolation(Store store) {
        Store s = new Store("april", "Апрель", "43",
                "г. Краснодар, ул. Северная, 510", Double.NaN, Double.NaN, "", tags());
        DataSet ds = new DataSet();
        Node a = new Node(new LatLon(LAT, LON));
        Node b = new Node(new LatLon(LAT, LON + 0.001));
        a.put("addr:street", "Северная");
        a.put("addr:housenumber", "500");
        b.put("addr:street", "Северная");
        b.put("addr:housenumber", "520");
        ds.addPrimitive(a);
        ds.addPrimitive(b);
        Way w = new Way();
        w.addNode(a);
        w.addNode(b);
        w.put("addr:interpolation", "all");
        ds.addPrimitive(w);

        Match m = Matcher.check(s, ds);
        System.out.println("интерполяция: " + m.status + " guess="
                + (m.guess == null ? "нет" : m.guess.label())
                + " point=" + (m.guess == null ? "-" : m.guess.point));
    }

    private static void nearHouse() {
        Store s = new Store("april", "Апрель", "",
                "г. Краснодар, ул. Московская, 133/1", Double.NaN, Double.NaN, "", tags());
        DataSet ds = new DataSet();
        Node n = new Node(new LatLon(LAT, LON));
        n.put("addr:street", "Московская улица");
        n.put("addr:housenumber", "133/1 с2");
        n.put("building", "retail");
        ds.addPrimitive(n);
        Match m = Matcher.check(s, ds);
        System.out.println("строение вместо дома: "
                + (m.guess == null ? "не найден" : m.guess.label()));
    }

    private static void betweenHouses() {
        Store s = new Store("april", "Апрель", "",
                "г. Краснодар, ул. Ивана Рослого, 18", Double.NaN, Double.NaN, "", tags());
        DataSet ds = new DataSet();
        for (int house : new int[] {10, 20}) {
            Node n = new Node(new LatLon(LAT, LON + (house == 10 ? 0 : 0.001)));
            n.put("addr:street", "улица Ивана Рослого");
            n.put("addr:housenumber", String.valueOf(house));
            n.put("building", "yes");
            ds.addPrimitive(n);
        }
        Match m = Matcher.check(s, ds);
        System.out.println("между домами: " + m.text() + " | "
                + (m.guess == null ? "нет" : m.guess.label())
                + " | отрезок=" + (m.guess != null && m.guess.from != null));
    }

    private static void streetOnly() {
        Store s = new Store("april", "Апрель", "",
                "г. Краснодар, ул. Ивана Рослого, 18", Double.NaN, Double.NaN, "", tags());
        DataSet ds = new DataSet();
        Node a = new Node(new LatLon(LAT, LON));
        Node b = new Node(new LatLon(LAT, LON + 0.002));
        ds.addPrimitive(a);
        ds.addPrimitive(b);
        Way w = new Way();
        w.addNode(a);
        w.addNode(b);
        w.put("highway", "residential");
        w.put("name", "улица Ивана Рослого");
        ds.addPrimitive(w);
        Match m = Matcher.check(s, ds);
        System.out.println("только улица: " + m.text() + " | "
                + (m.guess == null ? "нет" : m.guess.label())
                + " | линия=" + (m.guess != null && m.guess.anchor instanceof Way));
    }

    private static void trickyAddresses() {
        tricky("г. Краснодар, п. Знаменский ул. Первомайская, 47", "Первомайская", "47");
        tricky("г. Краснодар, им. Константина Гондаря, 97", "Константина Гондаря", "97");
    }

    private static void tricky(String address, String osmStreet, String house) {
        Store s = new Store("april", "Апрель", "", address,
                Double.NaN, Double.NaN, "", tags());
        DataSet ds = new DataSet();
        Node n = new Node(new LatLon(LAT, LON));
        n.put("addr:street", osmStreet);
        n.put("addr:housenumber", house);
        n.put("building", "yes");
        ds.addPrimitive(n);
        Match m = Matcher.check(s, ds);
        System.out.println("адрес «" + address + "» → "
                + (m.guess == null ? "не найден" : m.guess.label()));
    }

    private static void placeAtGuess() {
        Store s = new Store("april", "Апрель", "",
                "г. Краснодар, ул. Ивана Рослого, 18", Double.NaN, Double.NaN, "",
                tags());
        DataSet ds = new DataSet();
        Node house = new Node(new LatLon(LAT, LON));
        house.put("addr:street", "улица Ивана Рослого");
        house.put("addr:housenumber", "18");
        house.put("building", "yes");
        ds.addPrimitive(house);
        Match m = Matcher.check(s, ds);
        Applier.Result r = Applier.buildAt(ds, s, m.guess.point);
        Node created = (Node) r.touched.get(0);
        ds.addPrimitive(created);
        Match again = Matcher.check(s, ds);
        System.out.println("поставить точку: created=" + r.created
                + " addr=" + created.get("addr:street") + " " + created.get("addr:housenumber")
                + " match=" + again.status + " object=" + (again.primitive == created));
    }

    private static void fromFile() {
        String json = "{\"chain\":\"april\",\"points\":["
                + "{\"address\":\"г. Краснодар, ул. Северная, 510\",\"code\":\"42\","
                + "\"tags\":{\"amenity\":\"pharmacy\",\"name\":\"Апрель\","
                + "\"brand\":\"Апрель\",\"brand:wikidata\":\"Q114060847\"}}]}";
        PoiFile file = PoiFile.parse(json);
        Store s = file.stores.get(0);
        System.out.println("из файла: chain=" + file.chainId + " points=" + file.stores.size()
                + " coords=" + s.hasCoordinates() + " address=" + s.address);

        Applier.Result r = Applier.buildRow(new DataSet(),
                new org.openstreetmap.josm.plugins.chainpoi.ReviewTableModel.Row(
                        s, Matcher.check(s, new DataSet())));
        System.out.println("создание без координат: created=" + r.created
                + " skipped=" + r.skipped);
    }

    private static Map<String, String> tags() {
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("amenity", "pharmacy");
        tags.put("name", "Апрель");
        tags.put("name:ru", "Апрель");
        tags.put("brand", "Апрель");
        tags.put("brand:wikidata", "Q114060847");
        tags.put("healthcare", "pharmacy");
        return tags;
    }
}
