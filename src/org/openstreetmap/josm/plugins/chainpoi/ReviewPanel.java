package org.openstreetmap.josm.plugins.chainpoi;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;

import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.command.SequenceCommand;
import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.gui.dialogs.ToggleDialog;
import org.openstreetmap.josm.tools.Logging;
import org.openstreetmap.josm.tools.Shortcut;

/**
 * Панель «Сетевые магазины»: запрос данных сети, сверка с OSM, разбор по одному.
 */
public class ReviewPanel extends ToggleDialog {

    private static final double MAX_AREA = 0.5;
    /** Масштаб при переходе к магазину: ~80 м по высоте, чтобы был виден дом, а не район. */
    private static final double POINT_SPAN_DEG = 0.0007;

    private static final Color RED = new Color(0xB0, 0x00, 0x20);
    private static final Color ORANGE = new Color(0xB3, 0x5C, 0x00);
    private static final Color GREEN = new Color(0x1B, 0x7A, 0x1B);
    private static final Color VIOLET = new Color(0x6A, 0x3D, 0x9A);
    private static final Color BLUE = new Color(0x1B, 0x5E, 0x9A);
    /** Колонка с кнопкой «Пан.» в каждой строке. */
    private static final int PANO_COLUMN = 5;

    /** Источники, которые опрашиваются при проверке области. */
    private final KrasnoeBeloeProvider kbProvider = new KrasnoeBeloeProvider();
    private final WildberriesProvider wbProvider = new WildberriesProvider();
    private final RiglaProvider riglaProvider = new RiglaProvider();
    private final VkusnoProvider vkusnoProvider = new VkusnoProvider();
    private final RostiksProvider rostiksProvider = new RostiksProvider();
    private final BahetleProvider bahetleProvider = new BahetleProvider();
    private final YarcheProvider yarcheProvider = new YarcheProvider();
    private final MariaRaProvider mariaRaProvider = new MariaRaProvider();
    private final LukoilProvider lukoilProvider = new LukoilProvider();
    private final GazpromneftProvider gazpromneftProvider = new GazpromneftProvider();
    private final TatneftProvider tatneftProvider = new TatneftProvider();
    private final TaifProvider taifProvider = new TaifProvider();
    private final ToplineProvider toplineProvider = new ToplineProvider();
    private final NeftmagistralProvider neftmagistralProvider = new NeftmagistralProvider();
    private final List<ChainProvider> providers = List.of(
            new MagnitProvider(), new PyaterochkaProvider(), kbProvider, wbProvider,
            riglaProvider, vkusnoProvider, rostiksProvider, bahetleProvider,
            yarcheProvider, mariaRaProvider,
            lukoilProvider, gazpromneftProvider, tatneftProvider, taifProvider,
            toplineProvider, neftmagistralProvider);

    private final ReviewTableModel model = new ReviewTableModel();
    private final JTable table = new JTable(model);
    private final JLabel status = new JLabel("Область ещё не проверялась");
    private final JLabel hint = new JLabel(" ");
    private final JButton checkButton = new JButton("Проверить");
    private final JButton fileButton = new JButton("Импорт…");
    private final JButton applyButton = new JButton("Принять отмеченные");
    private final JButton cacheButton = new JButton("Кэш");
    private final JToggleButton badgeButton = new JToggleButton();
    private StoreBadgeLayer badgeLayer;
    private MapView badgeMapView;
    private boolean badgesEnabled = org.openstreetmap.josm.spi.preferences.Config.getPref()
            .getBoolean("chainpoi.badges", false);
    private final ReviewDetailPanel detail;
    private final CheckAction checkAction;

    /** Сети, для которых есть прямой источник данных. */
    private static final Set<String> DIRECT_CHAINS = Set.of(
            "magnit", "magnit-kosmetik", "pyaterochka",
            "krasnoe-beloe", "wildberries", "rigla", "vkusnoitochka", "rostics",
            "bahetle", "yarche", "maria-ra",
            "lukoil", "gazpromneft", "tatneft", "taif", "topline", "neftmagistral");

    /** Сети, загруженные из файла (для них переключателя нет). */
    private final Set<String> fileChains = new LinkedHashSet<>();
    /** Сети, которые реально запрашивались при последней проверке области. */
    private final Set<String> checkedChains = new LinkedHashSet<>();
    private final Set<String> enabledChains = new LinkedHashSet<>();

    /** Переключатели сетей: нажатая кнопка — сеть проверяется. */
    private final Map<String, JToggleButton> chainBoxes = new LinkedHashMap<>();
    /** Какие цепочки включает каждый переключатель (у групп их несколько). */
    private final Map<String, List<String>> boxChains = new LinkedHashMap<>();

    private List<Store> stores = Collections.emptyList();
    /** Точки, загруженные из файла: их нельзя терять при «Проверить». */
    private List<Store> fileStores = Collections.emptyList();
    /** Адресные точки, скрытые из таблицы: их зданий нет в загруженном слое. */
    private int hiddenUnplaced;
    /** Область последней проверки: строки «в OSM» и «закрылся» только по ней. */
    private transient Bounds checkedBounds;
    /** Сети, данные которых уже применялись: попадут в источник changeset. */
    private final Set<String> usedSources = new LinkedHashSet<>();
    /** Временная подсветка объекта после «Показать на карте». */
    private transient FlashMarker flashMarker;
    private transient StoreMarker storeMarker;
    /** Режим сортировки таблицы: status, network, type, none. */
    private String sortMode = loadSortMode();
    private boolean sortAscending = org.openstreetmap.josm.spi.preferences.Config.getPref()
            .getBoolean("chainpoi.sortAscending", true);
    private static final String SORT_STATUS = "status";
    private static final String SORT_NETWORK = "network";
    private static final String SORT_TYPE = "type";
    private static final String SORT_NONE = "none";
    private final JButton sortButton = new JButton();
    private final JPopupMenu sortMenu = new JPopupMenu();
    private final Map<String, JRadioButtonMenuItem> sortModeItems = new LinkedHashMap<>();
    private final JRadioButtonMenuItem sortAscItem = new JRadioButtonMenuItem("↑ По возрастанию");
    private final JRadioButtonMenuItem sortDescItem = new JRadioButtonMenuItem("↓ По убыванию");

    public ReviewPanel() {
        super("Сетевые магазины", "chainpoi",
                "Сверка магазинов торговых сетей с данными OSM", null, 460, true);
        this.checkAction = new CheckAction(this);
        this.detail = new ReviewDetailPanel(new DetailListener());

        JPanel content = new JPanel(new BorderLayout(0, 2));

        JPanel top = new JPanel(new BorderLayout(6, 0));
        JPanel topButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        topButtons.add(checkButton);
        topButtons.add(fileButton);
        cacheButton.setToolTipText("Удалить сохранённые списки сетей; "
                + "при следующей проверке данные скачаются заново");
        cacheButton.setMargin(new java.awt.Insets(1, 4, 1, 4));
        cacheButton.addActionListener(e -> clearCaches());
        topButtons.add(cacheButton);
        badgeButton.setIcon(chainIcon("chainpoi", 18));
        badgeButton.setSelected(badgesEnabled);
        badgeButton.setFocusable(false);
        badgeButton.setMargin(new java.awt.Insets(1, 3, 1, 3));
        badgeButton.setToolTipText("Показывать значки сетей на карте");
        badgeButton.addActionListener(e -> toggleBadges());
        topButtons.add(badgeButton);
        top.add(topButtons, BorderLayout.WEST);
        top.add(status, BorderLayout.CENTER);
        buildSortControl();
        top.add(sortButton, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout(0, 2));
        north.add(top, BorderLayout.NORTH);
        north.add(buildChainRow(), BorderLayout.SOUTH);
        content.add(north, BorderLayout.NORTH);

        table.setFillsViewportHeight(true);
        table.setRowHeight(20);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        int[] widths = {26, 158, 145, 40, 140, 48};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        table.getColumnModel().getColumn(0).setMaxWidth(26);
        table.getColumnModel().getColumn(3).setMaxWidth(46);
        table.getColumnModel().getColumn(PANO_COLUMN).setMaxWidth(56);
        table.getColumnModel().getColumn(PANO_COLUMN).setCellRenderer(new PanoRenderer());
        table.getColumnModel().getColumn(4).setCellRenderer(new RefRenderer());
        table.setDefaultRenderer(String.class, new StatusRenderer());
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateDetail();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int viewCol = table.columnAtPoint(e.getPoint());
                int viewRow = table.rowAtPoint(e.getPoint());
                if (viewRow < 0) {
                    return;
                }
                ReviewTableModel.Row row = model.getRow(table.convertRowIndexToModel(viewRow));
                if (row == null) {
                    return;
                }
                int modelCol = table.convertColumnIndexToModel(viewCol);
                if (modelCol == PANO_COLUMN) {
                    openPanorama(row);
                } else if (modelCol == 4 && e.getClickCount() == 1) {
                    openOsm(row.objectRef());
                } else if (e.getClickCount() == 2) {
                    showOnMap(row);
                }
            }
        });
        addRowMenu();

        JPanel center = new JPanel(new BorderLayout(0, 2));
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setMinimumSize(new java.awt.Dimension(100, 60));
        detail.setPreferredSize(new java.awt.Dimension(320, 205));
        detail.setMinimumSize(new java.awt.Dimension(100, 120));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, detail);
        split.setResizeWeight(0.35);
        split.setContinuousLayout(true);
        split.setBorder(null);
        split.setDividerSize(6);
        split.setDividerLocation(0.42);
        center.add(split, BorderLayout.CENTER);
        content.add(center, BorderLayout.CENTER);

        applyButton.setPreferredSize(new java.awt.Dimension(140, 24));
        JPanel bottom = new JPanel(new BorderLayout(6, 0));
        bottom.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 4, 0, 0));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        left.add(applyButton);
        bottom.add(left, BorderLayout.WEST);
        hint.setForeground(BLUE);
        bottom.add(hint, BorderLayout.CENTER);
        bottom.add(githubLink("https://github.com/Glebzilla/josm-chainpoi",
                "<html>github.com/Glebzilla/<br>josm-chainpoi</html>"), BorderLayout.EAST);
        content.add(bottom, BorderLayout.SOUTH);

        checkButton.addActionListener(e -> checkArea());
        checkButton.setToolTipText("Запросить магазины сетей для видимой области");
        fileButton.addActionListener(e -> loadFile());
        fileButton.setToolTipText("Загрузить точки из JSON, сохранённого в браузере "
                + "(для Ozon и других сетей без открытого API)");
        applyButton.addActionListener(e -> applySelected());

        createLayout(content, false, Collections.emptyList());
        updateStatus();
    }

    public CheckAction getCheckAction() {
        return checkAction;
    }

    // ------------------------------------------------------------------
    // сверка
    // ------------------------------------------------------------------

    public void checkArea() {
        if (MainApplication.getMap() == null) {
            status.setText("Карта не открыта");
            return;
        }
        MapView mv = MainApplication.getMap().mapView;
        Bounds bounds = mv.getRealBounds();
        if (bounds == null) {
            status.setText("Не удалось определить область");
            return;
        }
        double area = (bounds.getMaxLat() - bounds.getMinLat())
                * (bounds.getMaxLon() - bounds.getMinLon());
        if (area > MAX_AREA) {
            status.setText("Область слишком большая — приблизьте карту");
            return;
        }

        DataSet ds = editDataSet();
        if (ds == null) {
            status.setText("Сначала загрузите данные OSM");
            return;
        }

        if (enabledChains.contains("krasnoe-beloe")) {
            if (!kbProvider.hasFreshCache(bounds)) {
                int answer = JOptionPane.showConfirmDialog(this,
                        "Загрузить данные «Красное&Белое»?\n\n"
                        + "Около 76 запросов к krasnoeibeloe.ru, 6–7 МБ.\n"
                        + "Кэш хранится 7 дней, без загрузки сеть не проверяется.",
                        "Сетевые магазины", JOptionPane.YES_NO_OPTION,
                        JOptionPane.QUESTION_MESSAGE);
                kbProvider.setAllowDownload(answer == JOptionPane.YES_OPTION);
            } else {
                kbProvider.setAllowDownload(true);
            }
        } else {
            kbProvider.setAllowDownload(false);
        }
        kbProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));

        if (enabledChains.contains("wildberries")) {
            if (!wbProvider.hasFreshCache(bounds)) {
                int answer = JOptionPane.showConfirmDialog(this,
                        "Загрузить справочник Wildberries?\n\n"
                        + "Один файл ~75 МБ, около 72 тыс. ПВЗ (постаматы пропускаются).\n"
                        + "Кэш хранится 7 дней, без загрузки сеть не проверяется.",
                        "Сетевые магазины", JOptionPane.YES_NO_OPTION,
                        JOptionPane.QUESTION_MESSAGE);
                wbProvider.setAllowDownload(answer == JOptionPane.YES_OPTION);
            } else {
                wbProvider.setAllowDownload(true);
            }
        } else {
            wbProvider.setAllowDownload(false);
        }
        wbProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));

        if (enabledChains.contains("yarche")) {
            if (!yarcheProvider.hasFreshCache(bounds)) {
                int answer = JOptionPane.showConfirmDialog(this,
                        "Загрузить список «Ярче!»?\n\n"
                        + "31 запрос по регионам, несколько МБ.\n"
                        + "Кэш хранится 7 дней, без загрузки сеть не проверяется.",
                        "Сетевые магазины", JOptionPane.YES_NO_OPTION,
                        JOptionPane.QUESTION_MESSAGE);
                yarcheProvider.setAllowDownload(answer == JOptionPane.YES_OPTION);
            } else {
                yarcheProvider.setAllowDownload(true);
            }
        } else {
            yarcheProvider.setAllowDownload(false);
        }

        if (enabledChains.contains("rostics")) {
            if (!rostiksProvider.hasFreshCache(bounds)) {
                int answer = JOptionPane.showConfirmDialog(this,
                        "Загрузить данные «Ростикса»?\n\n"
                        + "Один запрос, около 6 МБ: все рестораны России.\n"
                        + "Кэш хранится 7 дней, без загрузки сеть не проверяется.",
                        "Сетевые рестораны", JOptionPane.YES_NO_OPTION,
                        JOptionPane.QUESTION_MESSAGE);
                rostiksProvider.setAllowDownload(answer == JOptionPane.YES_OPTION);
            } else {
                rostiksProvider.setAllowDownload(true);
            }
        } else {
            rostiksProvider.setAllowDownload(false);
        }

        if (enabledChains.contains("maria-ra")) {
            // Один небольшой запрос: кэш только рядом с областью, разрешение не спрашиваем.
            mariaRaProvider.setAllowDownload(true);
        } else {
            mariaRaProvider.setAllowDownload(false);
        }

        boolean fuelEnabled = enabledChains.contains("lukoil")
                || enabledChains.contains("gazpromneft")
                || enabledChains.contains("tatneft")
                || enabledChains.contains("taif")
                || enabledChains.contains("topline")
                || enabledChains.contains("neftmagistral");
        if (fuelEnabled) {
            boolean fresh = true;
            if (enabledChains.contains("lukoil") && !lukoilProvider.hasFreshCache(bounds)) {
                fresh = false;
            }
            if (enabledChains.contains("gazpromneft") && !gazpromneftProvider.hasFreshCache(bounds)) {
                fresh = false;
            }
            if (enabledChains.contains("tatneft") && !tatneftProvider.hasFreshCache(bounds)) {
                fresh = false;
            }
            if (enabledChains.contains("taif") && !taifProvider.hasFreshCache(bounds)) {
                fresh = false;
            }
            if (enabledChains.contains("topline") && !toplineProvider.hasFreshCache(bounds)) {
                fresh = false;
            }
            if (enabledChains.contains("neftmagistral")
                    && !neftmagistralProvider.hasFreshCache(bounds)) {
                fresh = false;
            }
            boolean allow = true;
            if (!fresh) {
                int answer = JOptionPane.showConfirmDialog(this,
                        "Загрузить данные АЗС?\n\n"
                        + "Лукойл, Газпромнефть, Татнефть, ТАИФ-НК, Топлайн и Нефтьмагистраль —\n"
                        + "до шести запросов, около 8 МБ.\n"
                        + "В кэш попадут только АЗС рядом с текущей областью.\n"
                        + "Кэш хранится 7 дней.",
                        "Сетевые АЗС", JOptionPane.YES_NO_OPTION,
                        JOptionPane.QUESTION_MESSAGE);
                allow = answer == JOptionPane.YES_OPTION;
            }
            lukoilProvider.setAllowDownload(allow);
            gazpromneftProvider.setAllowDownload(allow);
            tatneftProvider.setAllowDownload(allow);
            taifProvider.setAllowDownload(allow);
            toplineProvider.setAllowDownload(allow);
            neftmagistralProvider.setAllowDownload(allow);
        } else {
            lukoilProvider.setAllowDownload(false);
            gazpromneftProvider.setAllowDownload(false);
            tatneftProvider.setAllowDownload(false);
            taifProvider.setAllowDownload(false);
            toplineProvider.setAllowDownload(false);
            neftmagistralProvider.setAllowDownload(false);
        }

        riglaProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        vkusnoProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        rostiksProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        bahetleProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        yarcheProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        mariaRaProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        lukoilProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        gazpromneftProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        tatneftProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        taifProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        toplineProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));
        neftmagistralProvider.setProgress(text -> SwingUtilities.invokeLater(() -> status.setText(text)));

        checkButton.setEnabled(false);
        applyButton.setEnabled(false);
        status.setText("Запрос к сетям…");

        Bounds query = bounds;
        Set<String> enabled = new java.util.HashSet<>(enabledChains);
        new Thread(() -> {
            try {
                List<Store> fetched = new ArrayList<>();
                Set<String> checked = new java.util.HashSet<>();
                for (ChainProvider provider : providers) {
                    boolean on = enabled.contains(provider.id())
                            || ("magnit".equals(provider.id())
                                && enabled.contains("magnit-kosmetik"));
                    if (!on) {
                        continue;
                    }
                    try {
                        fetched.addAll(provider.fetch(query));
                        checked.add(provider.id());
                        if ("magnit".equals(provider.id())) {
                            checked.add("magnit-kosmetik");
                        }
                    } catch (Exception ex) {
                        Logging.warn("chainpoi: " + provider.name() + ": " + ex.getMessage());
                    }
                }
                // Импортированные точки живут отдельно от живых источников:
                // «Проверить» не должно их выбрасывать.
                fetched.addAll(fileStores);
                SwingUtilities.invokeLater(() -> {
                    checkedChains.clear();
                    checkedChains.addAll(checked);
                    stores = fetched;
                    checkedBounds = query;
                    rebuild();
                    status.setText(foundShort(fetched));
                    status.setToolTipText(foundText(fetched));
                    checkButton.setEnabled(true);
                    applyButton.setEnabled(true);
                });
            } catch (Exception ex) {
                Logging.error(ex);
                SwingUtilities.invokeLater(() -> {
                    status.setText("Ошибка: " + ex.getMessage());
                    checkButton.setEnabled(true);
                    applyButton.setEnabled(true);
                });
            }
        }, "chainpoi-fetch").start();
    }

    /** Включает/выключает значки сетей поверх карты. */
    private void toggleBadges() {
        badgesEnabled = badgeButton.isSelected();
        org.openstreetmap.josm.spi.preferences.Config.getPref()
                .putBoolean("chainpoi.badges", badgesEnabled);
        badgeButton.setToolTipText(badgesEnabled
                ? "Скрыть значки сетей на карте" : "Показывать значки сетей на карте");
        if (!badgesEnabled) {
            removeBadgeLayer();
            status.setText("Значки сетей выключены");
            return;
        }
        MapView mv = MainApplication.getMap() == null ? null : MainApplication.getMap().mapView;
        if (mv == null) {
            badgesEnabled = false;
            badgeButton.setSelected(false);
            status.setText("Нет карты для значков");
            return;
        }
        if (badgeLayer == null || badgeMapView != mv) {
            removeBadgeLayer();
            badgeMapView = mv;
            badgeLayer = new StoreBadgeLayer(mv, id -> chainIcon(iconFor(id), 22));
            mv.addTemporaryLayer(badgeLayer);
        }
        updateBadgeLayer();
        status.setText("Значки сетей включены");
    }

    private void removeBadgeLayer() {
        if (badgeLayer != null && badgeMapView != null) {
            badgeMapView.removeTemporaryLayer(badgeLayer);
        }
        badgeLayer = null;
        badgeMapView = null;
    }

    private void updateBadgeLayer() {
        if (!badgesEnabled) {
            return;
        }
        MapView mv = MainApplication.getMap() == null ? null : MainApplication.getMap().mapView;
        if (mv == null) {
            return;
        }
        if (badgeLayer == null || badgeMapView != mv) {
            removeBadgeLayer();
            badgeMapView = mv;
            badgeLayer = new StoreBadgeLayer(mv, id -> chainIcon(iconFor(id), 22));
            mv.addTemporaryLayer(badgeLayer);
        }
        List<Store> visible = new ArrayList<>();
        for (Store s : stores) {
            if (enabledChains.contains(s.chainId) && s.hasCoordinates()) {
                visible.add(s);
            }
        }
        badgeLayer.setStores(visible);
    }

    /** Удаляет кэши всех сетей; данные скачаются при следующей проверке. */
    private void clearCaches() {
        int answer = JOptionPane.showConfirmDialog(this,
                "Удалить сохранённые списки сетей?\n\n"
                + "При следующей проверке данные скачаются заново, "
                + "включая справочник Wildberries (~75 МБ) и регионы «Ярче!».",
                "Сетевые магазины", JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        int removed = Caches.clearAll();
        status.setText(removed == 0 ? "Кэш уже пуст" : "Кэш очищен: " + removed + " файл(ов)");
    }

    /** Загружает выгрузку, сохранённую букмарклетом на сайте сети. */
    private void loadFile() {
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
        chooser.setDialogTitle("Выгрузка из браузера (JSON)");
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("JSON", "json"));
        if (chooser.showOpenDialog(this) != javax.swing.JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            PoiFile file = PoiFile.read(chooser.getSelectedFile().toPath());
            fileChains.clear();
            for (Store s : file.stores) {
                fileChains.add(s.chainId);
            }
            updateEnabledChains();
            List<Store> inView = filterToView(file.stores);
            if (inView.isEmpty()) {
                JOptionPane.showMessageDialog(this,
                        "В видимой области нет точек из файла.\nПодвиньте карту и загрузите снова.",
                        "Сетевые магазины", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            fileStores = new ArrayList<>(inView);
            stores = inView;
            checkedBounds = MainApplication.getMap() == null ? null
                    : MainApplication.getMap().mapView.getRealBounds();
            rebuild();
            status.setText("Загружено " + inView.size() + " из " + file.stores.size()
                    + " точек: " + chooser.getSelectedFile().getName());
        } catch (Exception ex) {
            Logging.error(ex);
            javax.swing.JOptionPane.showMessageDialog(this,
                    "Не удалось прочитать файл:\n" + ex.getMessage(),
                    "Сетевые магазины", javax.swing.JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Оставляет точки в видимой области (с запасом), чтобы не сверять тысячи объектов. */
    private static List<Store> filterToView(List<Store> all) {
        if (MainApplication.getMap() == null) {
            return all;
        }
        Bounds view = MainApplication.getMap().mapView.getRealBounds();
        if (view == null) {
            return all;
        }
        double margin = Math.max(view.getHeight(), view.getWidth()) * 0.5;
        Bounds wide = new Bounds(
                view.getMinLat() - margin, view.getMinLon() - margin,
                view.getMaxLat() + margin, view.getMaxLon() + margin);
        List<Store> out = new ArrayList<>();
        for (Store s : all) {
            // У сети только адреса — отфильтровать по координатам нельзя.
            if (!s.hasCoordinates() || wide.contains(new LatLon(s.lat, s.lon))) {
                out.add(s);
            }
        }
        return out;
    }

    /** Короткая подпись на кнопке: полное имя — в подсказке. */
    private static String shortChainName(String chainId, String fallback) {
        switch (chainId) {
            case "magnit-kosmetik":
                return "М.Кос";
            case "pyaterochka":
                return "5ка";
            case "wildberries":
                return "WB";
            case "krasnoe-beloe":
                return "К&Б";
            case "yarche":
                return "Ярче";
            case "maria-ra":
                return "М-Ра";
            case "lukoil":
                return "Лукойл";
            case "gazpromneft":
                return "ГПН";
            case "tatneft":
                return "Татнефть";
            case "taif":
                return "ТАИФ";
            case "topline":
                return "ТПЛ";
            case "neftmagistral":
                return "НМ";
            case "vkusnoitochka":
                return "Вкусно";
            case "bahetle":
                return "Бахетле";
            default:
                return fallback;
        }
    }

    /** Компактное меню сортировки: режим + направление. */
    private void buildSortControl() {
        ButtonGroup modes = new ButtonGroup();
        addSortMode(modes, SORT_STATUS, "По статусу");
        addSortMode(modes, SORT_NETWORK, "По сети");
        addSortMode(modes, SORT_TYPE, "По типу");
        addSortMode(modes, SORT_NONE, "Без сортировки");

        sortMenu.addSeparator();
        ButtonGroup directions = new ButtonGroup();
        directions.add(sortAscItem);
        directions.add(sortDescItem);
        sortAscItem.addActionListener(e -> setSortAscending(true));
        sortDescItem.addActionListener(e -> setSortAscending(false));
        sortMenu.add(sortAscItem);
        sortMenu.add(sortDescItem);

        sortButton.setFocusable(false);
        sortButton.setMargin(new java.awt.Insets(0, 4, 0, 2));
        sortButton.addActionListener(e -> {
            updateSortMenu();
            sortMenu.show(sortButton,
                    sortButton.getWidth() - sortMenu.getPreferredSize().width,
                    sortButton.getHeight());
        });
        updateSortButton();
    }

    private void addSortMode(ButtonGroup group, String mode, String label) {
        JRadioButtonMenuItem item = new JRadioButtonMenuItem(label);
        item.addActionListener(e -> setSortMode(mode));
        group.add(item);
        sortMenu.add(item);
        sortModeItems.put(mode, item);
    }

    private void updateSortMenu() {
        JRadioButtonMenuItem item = sortModeItems.get(sortMode);
        if (item != null) {
            item.setSelected(true);
        }
        boolean sorted = !SORT_NONE.equals(sortMode);
        sortAscItem.setEnabled(sorted);
        sortDescItem.setEnabled(sorted);
        sortAscItem.setSelected(sorted && sortAscending);
        sortDescItem.setSelected(sorted && !sortAscending);
    }

    private void setSortMode(String mode) {
        if (!isSortMode(mode)) {
            return;
        }
        sortMode = mode;
        org.openstreetmap.josm.spi.preferences.Config.getPref()
                .put("chainpoi.sortMode", mode);
        // Старая настройка остаётся для совместимости.
        org.openstreetmap.josm.spi.preferences.Config.getPref()
                .putBoolean("chainpoi.sort", !SORT_NONE.equals(mode));
        updateSortButton();
        resort();
    }

    private void setSortAscending(boolean ascending) {
        sortAscending = ascending;
        org.openstreetmap.josm.spi.preferences.Config.getPref()
                .putBoolean("chainpoi.sortAscending", ascending);
        updateSortButton();
        resort();
    }

    private void updateSortButton() {
        String label = sortModeLabel(sortMode);
        if (!SORT_NONE.equals(sortMode)) {
            label += sortAscending ? " ↑" : " ↓";
        }
        sortButton.setText(label + " ▾");
        sortButton.setToolTipText("Сортировка: " + sortModeLabel(sortMode)
                + (SORT_NONE.equals(sortMode) ? "" : directionHint()));
    }

    private String directionHint() {
        if (sortAscending) {
            switch (sortMode) {
                case SORT_STATUS:
                    return ", сначала проблемные";
                case SORT_NETWORK:
                    return ", по алфавиту";
                case SORT_TYPE:
                    return ", продукты → ПВЗ";
                default:
                    return "";
            }
        }
        switch (sortMode) {
            case SORT_STATUS:
                return ", сначала готовые";
            case SORT_NETWORK:
                return ", в обратном алфавитном порядке";
            case SORT_TYPE:
                return ", ПВЗ → продукты";
            default:
                return "";
        }
    }

    private static String sortModeLabel(String mode) {
        if (SORT_NETWORK.equals(mode)) {
            return "По сети";
        }
        if (SORT_TYPE.equals(mode)) {
            return "По типу";
        }
        if (SORT_NONE.equals(mode)) {
            return "Без сортировки";
        }
        return "По статусу";
    }

    private static boolean isSortMode(String mode) {
        return SORT_STATUS.equals(mode) || SORT_NETWORK.equals(mode)
                || SORT_TYPE.equals(mode) || SORT_NONE.equals(mode);
    }

    private static String loadSortMode() {
        String mode = org.openstreetmap.josm.spi.preferences.Config.getPref()
                .get("chainpoi.sortMode", "");
        if (isSortMode(mode)) {
            return mode;
        }
        return org.openstreetmap.josm.spi.preferences.Config.getPref()
                .getBoolean("chainpoi.sort", true) ? SORT_STATUS : SORT_NONE;
    }

    /** Ряд переключателей под кнопками: какие сети проверять. */
    private JPanel buildChainRow() {
        List<java.awt.Component> items = new ArrayList<>();
        java.util.Set<String> groupsDone = new java.util.HashSet<>();
        for (Profile profile : Profiles.all()) {
            if (profile.fileOnly) {
                continue;
            }
            if (!DIRECT_CHAINS.contains(profile.id)) {
                javax.swing.Icon icon = chainIcon(iconFor(profile.id), 18);
                javax.swing.JLabel hintLabel = new javax.swing.JLabel(profile.name, greyIcon(icon),
                        javax.swing.SwingConstants.LEADING);
                hintLabel.setForeground(new java.awt.Color(0x99, 0x99, 0x99));
                hintLabel.setIconTextGap(4);
                hintLabel.setToolTipText("В разработке: источника данных пока нет — "
                        + "только импорт из файла");
                items.add(hintLabel);
                continue;
            }

            String key;
            String label;
            String iconName;
            List<String> ids;
            boolean onByDefault;
            if (profile.group != null) {
                if (!groupsDone.add(profile.group)) {
                    continue;
                }
                key = "group:" + profile.group;
                label = profile.group;
                iconName = "АЗС".equals(profile.group) ? "chain-fuel" : "chain-pharmacy";
                ids = new ArrayList<>();
                for (Profile p : Profiles.all()) {
                    if (DIRECT_CHAINS.contains(p.id) && profile.group.equals(p.group)) {
                        ids.add(p.id);
                    }
                }
                onByDefault = true;
            } else {
                key = profile.id;
                label = shortChainName(profile.id, profile.name);
                iconName = iconFor(profile.id);
                ids = List.of(profile.id);
                onByDefault = !"krasnoe-beloe".equals(profile.id)
                        && !"wildberries".equals(profile.id);
            }

            // Запоминаем выбор пользователя: иначе К&Б и WB после каждого
            // перезапуска снова выключены, хотя их включили вручную.
            onByDefault = org.openstreetmap.josm.spi.preferences.Config.getPref()
                    .getBoolean("chainpoi.chain." + key, onByDefault);

            javax.swing.Icon icon = chainIcon(iconName, 18);
            JToggleButton box = new JToggleButton(label, icon);
            box.putClientProperty("icon-on", icon);
            box.putClientProperty("icon-off", greyIcon(icon));
            box.setSelected(onByDefault);
            box.setFocusable(false);
            box.setMargin(new java.awt.Insets(1, 3, 1, 3));
            box.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
            box.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
            box.setIconTextGap(1);
            String tip = profile.group != null
                    ? "Проверять все сети группы «" + label + "»"
                    : "Проверять сеть «" + profile.name + "»"
                      + ("krasnoe-beloe".equals(profile.id)
                         ? " — при первой проверке данные качаются по регионам (~6–7 МБ)"
                         : "wildberries".equals(profile.id)
                         ? " — при первой проверке качается общий справочник (~75 МБ)"
                         : "yarche".equals(profile.id)
                         ? " — при первой проверке 31 запрос по регионам" : "");
            box.setToolTipText(tip);
            box.addActionListener(e -> {
                org.openstreetmap.josm.spi.preferences.Config.getPref()
                        .putBoolean("chainpoi.chain." + key, box.isSelected());
                styleChain(box);
                updateEnabledChains();
                rebuild();
            });
            styleChain(box);
            chainBoxes.put(key, box);
            boxChains.put(key, ids);
            if (onByDefault) {
                enabledChains.addAll(ids);
            }
            items.add(box);
        }

        JPanel result = new JPanel();
        result.setLayout(new javax.swing.BoxLayout(result, javax.swing.BoxLayout.Y_AXIS));
        for (int i = 0; i < items.size(); i += 5) {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            for (int j = i; j < Math.min(i + 5, items.size()); j++) {
                row.add(items.get(j));
            }
            result.add(row);
        }
        return result;
    }

    /** Выключенная сеть — серая иконка и серый текст. */
    private static void styleChain(JToggleButton box) {
        boolean on = box.isSelected();
        box.setIcon((javax.swing.Icon) box.getClientProperty(on ? "icon-on" : "icon-off"));
        box.setForeground(on ? javax.swing.UIManager.getColor("Button.foreground")
                : new java.awt.Color(0x99, 0x99, 0x99));
    }

    private static javax.swing.Icon greyIcon(javax.swing.Icon icon) {
        if (icon instanceof javax.swing.ImageIcon) {
            java.awt.Image grey = javax.swing.GrayFilter.createDisabledImage(
                    ((javax.swing.ImageIcon) icon).getImage());
            return new javax.swing.ImageIcon(grey);
        }
        return icon;
    }

    private void updateEnabledChains() {
        enabledChains.clear();
        for (Map.Entry<String, JToggleButton> e : chainBoxes.entrySet()) {
            if (e.getValue().isSelected()) {
                List<String> ids = boxChains.get(e.getKey());
                if (ids != null) {
                    enabledChains.addAll(ids);
                }
            }
        }
        enabledChains.addAll(fileChains);
    }

    private static String iconFor(String chainId) {
        switch (chainId) {
            case "magnit":
                return "chain-magnit";
            case "magnit-kosmetik":
                return "chain-kosmetik";
            case "pyaterochka":
                return "chain-pyaterochka";
            case "krasnoe-beloe":
                return "chain-kb";
            case "ozon":
                return "chain-ozon";
            case "ozon-box":
                return "chain-ozon-box";
            case "wildberries":
                return "chain-wildberries";
            case "rigla":
                return "chain-rigla";
            case "vkusnoitochka":
                return "chain-vkusno";
            case "rostics":
                return "chain-rostics";
            case "bahetle":
                return "chain-bahetle";
            case "yarche":
                return "chain-yarche";
            case "maria-ra":
                return "chain-maria-ra";
            case "lukoil":
                return "chain-lukoil";
            case "gazpromneft":
                return "chain-gazpromneft";
            case "tatneft":
                return "chain-tatneft";
            case "taif":
                return "chain-taif";
            case "topline":
            case "neftmagistral":
                return "chain-fuel";
            default:
                return "chainpoi";
        }
    }

    /** Значок сети одного размера: исходники бывают 16 и 20 px. */
    private static javax.swing.ImageIcon chainIcon(String iconName, int size) {
        javax.swing.Icon icon = org.openstreetmap.josm.tools.ImageProvider.get(iconName);
        if (!(icon instanceof javax.swing.ImageIcon)) {
            return new javax.swing.ImageIcon();
        }
        java.awt.Image image = ((javax.swing.ImageIcon) icon).getImage();
        if (image.getWidth(null) == size && image.getHeight(null) == size) {
            return (javax.swing.ImageIcon) icon;
        }
        return new javax.swing.ImageIcon(
                image.getScaledInstance(size, size, java.awt.Image.SCALE_SMOOTH));
    }

    /** Пересобирает таблицу по уже загруженным данным сети, без обращения к сайту. */
    private void rebuild() {
        DataSet ds = editDataSet();
        List<Store> active = new ArrayList<>();
        for (Store s : stores) {
            if (enabledChains.contains(s.chainId)) {
                active.add(s);
            }
        }
        updateBadgeLayer();
        List<ReviewTableModel.Row> rows = new ArrayList<>();
        Set<OsmPrimitive> used = new java.util.HashSet<>();
        int hidden = 0;
        // Индекс адресов нужен только сетям без координат. Для Магнита и других
        // сетей с координатами не тратим на него память и время.
        AddressGeocoder.Index addressIndex = null;
        for (Store s : active) {
            if (!s.hasCoordinates()) {
                addressIndex = AddressGeocoder.index(ds);
                break;
            }
        }
        for (Store s : active) {
            Match m = Matcher.check(s, ds, addressIndex);
            // Адресная сеть: без координат и без адреса в загруженном слое
            // строку не показываем — сверять и ставить её негде.
            if (!s.hasCoordinates() && m != null && !m.creatable && m.guess == null) {
                hidden++;
                continue;
            }
            rows.add(new ReviewTableModel.Row(s, m));
            if (m != null && m.primitive != null) {
                used.add(m.primitive);
            }
        }
        hiddenUnplaced = hidden;
        if (checkedBounds != null) {
            Set<String> checked = new java.util.HashSet<>(checkedChains);
            checked.retainAll(enabledChains);
            checked.addAll(fileChains);
            for (Match orphan : Matcher.orphans(active, ds, checkedBounds, checked)) {
                rows.add(new ReviewTableModel.Row(null, orphan));
                if (orphan.primitive != null) {
                    used.add(orphan.primitive);
                }
            }
            for (Match onlyOsm : Matcher.unreviewedOsm(ds, enabledChains, used, checkedBounds)) {
                rows.add(new ReviewTableModel.Row(null, onlyOsm));
            }
        }
        sortRows(rows);
        model.setRows(rows);
        updateStatus();
        if (!rows.isEmpty() && table.getSelectedRow() < 0) {
            table.setRowSelectionInterval(0, 0);
        }
    }

    /** «Найдено 14: Магнит 5, М.Косметик 4, Пятёрочка 5». */
    private static String foundText(List<Store> found) {
        Map<String, Integer> byChain = new LinkedHashMap<>();
        for (Store s : found) {
            byChain.merge(s.chainName, 1, Integer::sum);
        }
        StringBuilder sb = new StringBuilder("Найдено ").append(found.size());
        if (!byChain.isEmpty()) {
            sb.append(": ");
            boolean first = true;
            for (Map.Entry<String, Integer> e : byChain.entrySet()) {
                if (!first) {
                    sb.append(", ");
                }
                sb.append(e.getKey()).append(' ').append(e.getValue());
                first = false;
            }
        }
        return sb.toString();
    }

    private static String foundShort(List<Store> found) {
        Set<String> chains = new java.util.HashSet<>();
        for (Store s : found) {
            chains.add(s.chainName);
        }
        return "Найдено " + found.size() + (chains.isEmpty() ? "" : " · " + chains.size() + " сетей");
    }

    private static int rank(Match m) {
        if (m == null) {
            return 5;
        }
        switch (m.status) {
            case MISSING:
                return 0;
            case DIFF:
                return 1;
            case BAD:
                return 2;
            case ORPHAN:
                return 3;
            case OK:
                return 4;
            case OTHER_FORMAT:
                return m.diffs.isEmpty() ? 5 : 1;
            default:
                return 5;
        }
    }

    /** Маленькая ссылка на проект внизу панели. */
    private javax.swing.JLabel githubLink(String url, String text) {
        javax.swing.JLabel link = new javax.swing.JLabel(text);
        link.setFont(link.getFont().deriveFont(10f));
        link.setForeground(new java.awt.Color(0x77, 0x77, 0x77));
        link.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        link.setToolTipText(url);
        link.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 0, 0, 4));
        link.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                String error = org.openstreetmap.josm.tools.OpenBrowser.displayUrl(url);
                if (error != null) {
                    hint.setText("Не удалось открыть браузер: " + error);
                }
            }
        });
        return link;
    }

    private void updateStatus() {
        int missing = 0;
        int diff = 0;
        int bad = 0;
        int ok = 0;
        int orphan = 0;
        int other = 0;
        int created = 0;
        int noData = 0;
        int unplaced = 0;
        for (ReviewTableModel.Row r : model.getRows()) {
            if (r.match == null) {
                continue;
            }
            if (ReviewTableModel.isCreated(r)) {
                created++;
            }
            if (r.match.status == Match.Status.MISSING && !r.match.creatable) {
                unplaced++;
            }
            switch (r.match.status) {
                case MISSING:
                    missing++;
                    break;
                case DIFF:
                    diff++;
                    break;
                case BAD:
                    bad++;
                    break;
                case OK:
                    if (!ReviewTableModel.isCreated(r)) {
                        ok++;
                    }
                    break;
                case ORPHAN:
                    orphan++;
                    break;
                case OTHER_FORMAT:
                    other++;
                    break;
                case NO_DATA:
                    noData++;
                    break;
                default:
                    break;
            }
        }
        String full = "Всего " + model.getRows().size()
                + ": нет в OSM " + missing + ", расхождения " + diff
                + ", ошибки " + bad + ", ок " + ok + ", нет в сети " + orphan
                + ", другое " + other + ", создано " + created
                + ", без координат " + unplaced
                + ", скрыто без адреса в OSM " + hiddenUnplaced
                + ", не проверено " + noData;
        status.setText("Всего " + model.getRows().size() + " · нет " + missing
                + (unplaced > 0 ? " (без коорд. " + unplaced + ")" : "")
                + (hiddenUnplaced > 0 ? " · скрыто " + hiddenUnplaced : "")
                + " · расх. " + diff + " · ок " + ok);
        status.setToolTipText(full);
    }

    // ------------------------------------------------------------------
    // применение
    // ------------------------------------------------------------------

    private void applySelected() {
        DataSet ds = editDataSet();
        if (ds == null) {
            return;
        }
        Applier.Result result = Applier.build(ds, model.getRows());
        if (result.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Нечего применять.",
                    "Сетевые магазины", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (JOptionPane.showConfirmDialog(this, planText(result), "Сетевые магазины",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        List<ReviewTableModel.Row> applied = new ArrayList<>();
        for (ReviewTableModel.Row row : model.getRows()) {
            if (row.selected && row.match != null && row.match.canApply()) {
                applied.add(row);
            }
        }
        noteSources(ds, applied);
        run(result);
        rebuild();
    }

    /**
     * Создаёт точку в месте, найденном по адресу. Только по явной кнопке:
     * плагин сам такие точки не ставит.
     */
    private void placeAtGuess(ReviewTableModel.Row row) {
        DataSet ds = editDataSet();
        if (ds == null || row == null || row.match == null || row.store == null) {
            return;
        }
        AddressGeocoder.Guess guess = row.match.guess;
        if (guess == null || !guess.precise()) {
            hint.setText("Сначала загрузите дома: по этой строке нет точного места.");
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this,
                "Создать точку «" + row.store.displayName() + "» здесь?\n\n"
                + "Адрес: " + row.store.address + "\n"
                + "Место: " + guess.label() + "\n\n"
                + "Точка встанет в адрес, найденный в OSM, а не по координатам сети. "
                + "Проверьте положение по панорамам и при необходимости перетащите.",
                "Сетевые магазины", JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        Applier.Result result = Applier.buildAt(ds, row.store, guess.point);
        if (result.isEmpty()) {
            hint.setText("Не удалось создать точку.");
            return;
        }
        noteSources(ds, List.of(row));
        run(result);
        row.selected = false;
        row.reviewed = true;
        row.skipped = false;
        row.match = Matcher.check(row.store, ds);
        resort();
        updateStatus();
        selectRow(row);
        updateDetail();
        hint.setText("<html><body style='width:340px'>Создано: новая точка. "
                + "Она выделена — поправьте положение мышью и проверьте теги.</body></html>");
        hint.setForeground(BLUE);
    }

    /** Применяет одну строку — кнопка «Принять» в панели деталей. */
    private void applyRow(ReviewTableModel.Row row) {
        DataSet ds = editDataSet();
        if (ds == null) {
            return;
        }
        Applier.Result result = Applier.buildRow(ds, row);
        if (result.isEmpty()) {
            hint.setText(row.match != null && !row.match.creatable
                    ? "У сети нет координат: поставьте точку вручную и проверьте адрес."
                    : "Нечего применять.");
            hint.setForeground(BLUE);
            return;
        }
        noteSources(ds, List.of(row));
        row.applied.clear();
        if (row.match != null) {
            for (FieldDiff d : row.match.diffs) {
                if (d.accepted) {
                    row.applied.add(d);
                }
            }
        }
        run(result);
        row.selected = false;
        row.reviewed = true;
        row.skipped = false;

        if (row.store != null) {
            row.match = Matcher.check(row.store, ds);
        } else if (result.closed > 0) {
            model.getRows().remove(row);
        }
        resort();
        updateStatus();
        selectRow(row);
        updateDetail();
    }

    private void run(Applier.Result result) {
        UndoRedoHandler.getInstance().add(new SequenceCommand(summary(result), result.commands));
        DataSet ds = editDataSet();
        if (ds != null && !result.touched.isEmpty()) {
            ds.setSelected(result.touched);
        }
        showReminder(result);
    }

    /** Запоминает сайты сетей, данные которых применили: пополняет тег changeset. */
    private void noteSources(DataSet ds, java.util.Collection<ReviewTableModel.Row> rows) {
        if (ds == null) {
            return;
        }
        for (ReviewTableModel.Row row : rows) {
            if (row.store != null && row.store.chainId != null) {
                usedSources.add(row.store.chainId);
            }
        }
        String urls = Sources.join(usedSources);
        if (!urls.isEmpty()) {
            ds.addChangeSetTag(Sources.TAG, urls);
        }
    }

    /** Разобранные и пропущенные строки — вниз, остальные по важности. */
    private void resort() {
        sortRows(model.getRows());
        model.fireTableDataChanged();
    }

    /** Сортирует строки по выбранному режиму и направлению. */
    private void sortRows(List<ReviewTableModel.Row> rows) {
        if (SORT_NONE.equals(sortMode)) {
            return;
        }
        Comparator<ReviewTableModel.Row> comparator;
        switch (sortMode) {
            case SORT_NETWORK:
                comparator = Comparator
                        .comparing(ReviewPanel::chainNameFor, String.CASE_INSENSITIVE_ORDER)
                        .thenComparingInt(r -> r.reviewed ? 1 : 0)
                        .thenComparingInt(r -> rank(r.match));
                break;
            case SORT_TYPE:
                comparator = Comparator
                        .comparingInt(ReviewPanel::kindRankFor)
                        .thenComparing(ReviewPanel::chainNameFor, String.CASE_INSENSITIVE_ORDER)
                        .thenComparingInt(r -> r.reviewed ? 1 : 0)
                        .thenComparingInt(r -> rank(r.match));
                break;
            default:
                comparator = Comparator
                        .comparingInt((ReviewTableModel.Row r) -> r.reviewed ? 1 : 0)
                        .thenComparingInt(r -> rank(r.match));
                break;
        }
        if (!sortAscending) {
            comparator = comparator.reversed();
        }
        rows.sort(comparator);
    }

    private static String chainNameFor(ReviewTableModel.Row r) {
        if (r.store != null) {
            return r.store.chainName == null ? "" : r.store.chainName;
        }
        Profile p = r.match == null || r.match.primitive == null
                ? null : Profiles.find(r.match.primitive);
        return p == null ? "" : p.name;
    }

    private static int kindRankFor(ReviewTableModel.Row r) {
        if (r.store != null) {
            return Profiles.kindRank(r.store.chainId);
        }
        Profile p = r.match == null || r.match.primitive == null
                ? null : Profiles.find(r.match.primitive);
        return p == null ? 9 : Profiles.kindRank(p.id);
    }

    private String summary(Applier.Result r) {
        StringBuilder sb = new StringBuilder("Сетевые магазины");
        if (r.created > 0) {
            sb.append(": создано ").append(r.created);
        }
        if (r.updated > 0) {
            sb.append(": дополнено ").append(r.updated);
        }
        if (r.closed > 0) {
            sb.append(": закрыто ").append(r.closed);
        }
        return sb.toString();
    }

    private void showReminder(Applier.Result r) {
        String ref = r.touched.isEmpty() ? "" : ReviewTableModel.ref(r.touched.get(0));
        if ("новый".equals(ref)) {
            ref = "новая точка";
        }
        String text;
        if (r.created > 0) {
            text = "Создано: " + ref + ". Точка стоит по координатам сети — проверьте положение, "
                    + "её можно перетащить мышью.";
        } else if (r.closed > 0) {
            text = "Отмечено закрытым: " + ref + ".";
        } else {
            String keys = r.changedKeys.isEmpty() ? ""
                    : " (" + String.join(", ", r.changedKeys) + ")";
            text = "Изменено: " + ref + keys + ". Объект выделен на карте.";
        }
        hint.setText("<html><body style='width:300px'>" + text + "</body></html>");
        hint.setForeground(BLUE);
    }

    /** Что именно будет сделано — для окна подтверждения. */
    private String planText(Applier.Result r) {
        StringBuilder sb = new StringBuilder("<html><body style='width:420px'>");
        if (r.created > 0) {
            sb.append("Создать точек: ").append(r.created).append("<br>");
        }
        if (r.updated > 0) {
            sb.append("Дополнить объектов: ").append(r.updated).append("<br>");
        }
        if (r.closed > 0) {
            sb.append("Закрыть магазинов: ").append(r.closed).append("<br>");
        }
        sb.append("<br>");
        int shown = 0;
        for (ReviewTableModel.Row row : model.getRows()) {
            if (!row.selected || row.match == null || !row.match.canApply()) {
                continue;
            }
            if (shown >= 12) {
                sb.append("…<br>");
                break;
            }
            sb.append("• ").append(row.title());
            if (row.match.status == Match.Status.MISSING) {
                sb.append(" — создать точку");
            } else if (row.match.status == Match.Status.ORPHAN) {
                sb.append(" — закрылся?");
            } else {
                List<String> keys = new ArrayList<>();
                for (FieldDiff d : row.match.diffs) {
                    if (d.accepted) {
                        keys.add(d.key);
                    }
                }
                if (!keys.isEmpty()) {
                    sb.append(" — ").append(String.join(", ", keys));
                }
            }
            sb.append("<br>");
            shown++;
        }
        sb.append("<br>Применить? Загрузку на сервер делаете сами.</body></html>");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // навигация
    // ------------------------------------------------------------------

    private ReviewTableModel.Row selectedRow() {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) {
            return null;
        }
        int index = table.convertRowIndexToModel(viewRow);
        return model.getRow(index);
    }

    private void selectRow(ReviewTableModel.Row row) {
        for (int i = 0; i < model.getRows().size(); i++) {
            if (model.getRows().get(i) == row) {
                table.setRowSelectionInterval(i, i);
                table.scrollRectToVisible(table.getCellRect(i, 0, true));
                return;
            }
        }
    }

    private void moveSelection(int delta) {
        int size = model.getRows().size();
        if (size == 0) {
            return;
        }
        int current = table.getSelectedRow();
        int next = Math.max(0, Math.min(size - 1, current < 0 ? 0 : current + delta));
        table.setRowSelectionInterval(next, next);
        table.scrollRectToVisible(table.getCellRect(next, 0, true));
    }

    private void moveToNextReview() {
        int size = model.getRows().size();
        if (size == 0) {
            return;
        }
        int start = Math.max(0, table.getSelectedRow());
        for (int step = 1; step <= size; step++) {
            int i = (start + step) % size;
            ReviewTableModel.Row row = model.getRows().get(i);
            if (row.match != null && !row.reviewed && needsAttention(row.match)) {
                table.setRowSelectionInterval(i, i);
                table.scrollRectToVisible(table.getCellRect(i, 0, true));
                return;
            }
        }
    }

    private static boolean needsAttention(Match m) {
        return m.status == Match.Status.MISSING || m.status == Match.Status.DIFF
                || m.status == Match.Status.BAD || m.status == Match.Status.ORPHAN
                || (m.status == Match.Status.OTHER_FORMAT && !m.diffs.isEmpty());
    }

    private void updateDetail() {
        ReviewTableModel.Row row = selectedRow();
        detail.setRow(row, editDataSet());
        if (row != null && row.match != null
                && row.match.status == Match.Status.MISSING && !row.match.creatable) {
            AddressGeocoder.Guess g = row.match.guess;
            if (g != null && g.confidence == AddressGeocoder.Confidence.STREET) {
                AddressTags want = AddressTags.parseLoose(row.store.address);
                String missing = want == null || want.display().isEmpty()
                        ? row.store.address : want.display();
                hint.setText("<html><body style='width:440px'>Улица найдена, но здания «"
                        + missing + "» в загруженных данных нет. Загрузите или нарисуйте "
                        + "его и перепроверьте.</body></html>");
            } else if (g != null) {
                hint.setText("<html><body style='width:380px'>Предположительно здесь: "
                        + g.label() + ". Точку поставьте вручную — "
                        + "плагин её не создаёт.</body></html>");
            } else {
                hint.setText("Адрес в OSM не найден — поставьте точку вручную.");
            }
            hint.setForeground(BLUE);
        }
    }

    /**
     * Правый клик по строке. Короткий клик — обычное меню; зажатие (или сдвиг)
     * открывает «цветок»: ведём к лепестку и отпускаем кнопку.
     */
    private void addRowMenu() {
        MouseAdapter gestures = new MouseAdapter() {
            private javax.swing.Timer hold;
            private ReviewTableModel.Row row;
            private Point press;

            @Override
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isRightMouseButton(e)) {
                    return;
                }
                int viewRow = table.rowAtPoint(e.getPoint());
                if (viewRow < 0) {
                    return;
                }
                table.setRowSelectionInterval(viewRow, viewRow);
                row = model.getRow(table.convertRowIndexToModel(viewRow));
                if (row == null) {
                    return;
                }
                press = e.getPoint();
                PieMenu.resetSuppress();
                if (hold != null) {
                    hold.stop();
                }
                hold = new javax.swing.Timer(140, ev -> {
                    hold.stop();
                    openPie(row, press);
                });
                hold.setRepeats(false);
                hold.start();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (!SwingUtilities.isRightMouseButton(e) || press == null
                        || hold == null || !hold.isRunning()) {
                    return;
                }
                if (e.getPoint().distance(press) > 8) {
                    hold.stop();
                    openPie(row, press);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (!SwingUtilities.isRightMouseButton(e)) {
                    return;
                }
                if (hold != null) {
                    hold.stop();
                }
                if (PieMenu.suppressed()) {
                    press = null;
                    return;
                }
                if (row != null && press != null) {
                    buildRowMenu(row).show(table, e.getX(), e.getY());
                }
                press = null;
            }
        };
        table.addMouseListener(gestures);
        table.addMouseMotionListener(gestures);
    }

    /** Открывает цветок в точке нажатия (экранные координаты). */
    private void openPie(ReviewTableModel.Row row, Point at) {
        if (at == null) {
            return;
        }
        Point screen = new Point(at);
        SwingUtilities.convertPointToScreen(screen, table);
        Window owner = SwingUtilities.getWindowAncestor(table);
        if (!PieMenu.showRadial(owner, rowItems(row), screen)) {
            buildRowMenu(row).show(table, at.x, at.y);
        }
    }

    /** Действия над строкой — общие для обычного меню и «цветка». */
    private List<PieMenu.Item> rowItems(ReviewTableModel.Row row) {
        Match m = row.match;
        OsmPrimitive p = m == null ? null : m.primitive;

        boolean canAccept = m != null && m.canApply()
                && (m.status == Match.Status.MISSING || m.status == Match.Status.ORPHAN
                    || hasAccepted(row));
        boolean canSkip = m != null && m.status != Match.Status.OK;
        boolean canLocate = p != null || (row.store != null
                && (row.store.hasCoordinates() || (m != null && m.guess != null)));

        List<PieMenu.Item> items = new ArrayList<>();
        items.add(new PieMenu.Item("Принять", "Принять", PieMenu.Kind.ACCEPT,
                canAccept, () -> applyRow(row)));
        items.add(new PieMenu.Item("Пропустить", "Пропустить", PieMenu.Kind.SKIP,
                canSkip, () -> skipRow(row)));
        items.add(new PieMenu.Item("Показать на карте", "Показать", PieMenu.Kind.SHOW,
                canLocate, () -> showOnMap(row)));
        items.add(new PieMenu.Item("Выделить на карте", "Выделить", PieMenu.Kind.SELECT,
                p != null, () -> {
                    DataSet ds = editDataSet();
                    if (ds != null && p != null) {
                        ds.setSelected(p);
                        ensureVisible(p);
                    }
                }));
        items.add(new PieMenu.Item("Панорамы", "Панорамы", PieMenu.Kind.PANO,
                canLocate, () -> openPanorama(row)));
        return items;
    }

    private javax.swing.JMenuItem newMenuItem(String text) {
        javax.swing.JMenuItem item = new javax.swing.JMenuItem(text);
        item.setFont(item.getFont().deriveFont(11f));
        item.setMargin(new java.awt.Insets(0, 6, 0, 6));
        java.awt.Dimension pref = item.getPreferredSize();
        item.setPreferredSize(new java.awt.Dimension(
                Math.max(150, pref.width), 18));
        return item;
    }

    private javax.swing.JPopupMenu buildRowMenu(ReviewTableModel.Row row) {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        List<PieMenu.Item> items = rowItems(row);
        for (int i = 0; i < items.size(); i++) {
            PieMenu.Item item = items.get(i);
            javax.swing.JMenuItem mi = newMenuItem(item.label);
            mi.setEnabled(item.enabled);
            mi.addActionListener(e -> item.action.run());
            menu.add(mi);
            if (i == 1) {
                menu.addSeparator();
            }
        }
        return menu;
    }

    /** Пропустить строку: снять галочку, увести вниз и перейти к следующей. */
    private void skipRow(ReviewTableModel.Row row) {
        row.selected = false;
        row.reviewed = true;
        row.skipped = true;
        resort();
        selectRow(row);
        updateDetail();
        moveToNextReview();
    }

    private static boolean hasAccepted(ReviewTableModel.Row row) {
        if (row.match == null) {
            return false;
        }
        if (row.match.status == Match.Status.MISSING || row.match.status == Match.Status.ORPHAN) {
            return true;
        }
        for (FieldDiff d : row.match.diffs) {
            if (d.accepted) {
                return true;
            }
        }
        return false;
    }

    /** Выделяет объект, а если он вне кадра — подводит карту без смены масштаба. */
    private static void ensureVisible(OsmPrimitive p) {
        MapView mv = MainApplication.getMap() == null ? null : MainApplication.getMap().mapView;
        if (mv == null) {
            return;
        }
        org.openstreetmap.josm.data.osm.BBox bb = p.getBBox();
        LatLon c = bb.getCenter();
        if (c == null) {
            return;
        }
        Bounds view = mv.getRealBounds();
        if (view != null && view.contains(c)) {
            return;
        }
        double spanLat = view == null ? POINT_SPAN_DEG : view.getHeight();
        double spanLon = view == null ? POINT_SPAN_DEG : view.getWidth();
        mv.zoomTo(new Bounds(c, spanLat, spanLon));
    }

    /** Показывает магазин на карте вспышкой, не сдвигая и не масштабируя карту. */
    private void showOnMap(ReviewTableModel.Row row) {
        if (MainApplication.getMap() == null || row == null || row.match == null) {
            return;
        }
        OsmPrimitive p = row.match.primitive;
        if (p != null) {
            flash(p);
            return;
        }
        if (row.store != null && row.store.hasCoordinates()) {
            showStoreMarker(row.store);
            return;
        }
        AddressGeocoder.Guess guess = row.match.guess;
        if (guess != null) {
            if (guess.confidence == AddressGeocoder.Confidence.STREET
                    && guess.anchor != null) {
                flash(guess.anchor);
            }
            showGuessMarker(row.store, guess);
            return;
        }
        hint.setText("Адрес в OSM не найден — поставьте точку вручную.");
    }

    /** Оранжевый значок «предположительно здесь» — место по адресу, не по координатам. */
    private void showGuessMarker(Store store, AddressGeocoder.Guess guess) {
        MapView mv = MainApplication.getMap() == null ? null : MainApplication.getMap().mapView;
        if (mv == null || guess == null) {
            return;
        }
        if (storeMarker != null) {
            storeMarker.cancel();
            storeMarker = null;
        }
        if (guess.confidence == AddressGeocoder.Confidence.STREET) {
            // Улица уже подсвечена; точку в её центре не рисуем, чтобы не врать.
            AddressTags want = store == null ? null : AddressTags.parseLoose(store.address);
            String missing = want == null || want.display().isEmpty()
                    ? "с указанным адресом" : "«" + want.display() + "»";
            hint.setText("Улица найдена, но здания " + missing + " нет — "
                    + "загрузите или нарисуйте его и перепроверьте.");
            hint.setForeground(BLUE);
            return;
        }
        javax.swing.ImageIcon icon = store == null
                ? null : chainIcon(iconFor(store.chainId), 22);
        java.awt.Color orange = new java.awt.Color(0xE6, 0x7E, 0x00);
        java.awt.Color blue = new java.awt.Color(0x1B, 0x5E, 0x9A);
        StoreMarker marker = new StoreMarker(mv, guess.point, icon, orange, blue);
        hint.setText("Предположительно здесь: " + guess.label()
                + ". Точку нужно поставить вручную.");
        marker.setOnFinish(() -> {
            if (storeMarker == marker) {
                storeMarker = null;
            }
        });
        storeMarker = marker;
        mv.addTemporaryLayer(marker);
        marker.start();
        hint.setForeground(BLUE);
    }

    /** Меню ссылок из карточки: сайты сети, Яндекс.Карты, 2ГИС. */
    private void showLinkMenu(ReviewTableModel.Row row, java.awt.Component anchor) {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        Store store = row.store;
        LatLon c = null;
        if (row.match != null && row.match.primitive != null) {
            c = row.match.primitive.getBBox().getCenter();
        }
        if (c == null && row.match != null && row.match.guess != null) {
            c = row.match.guess.point;
        }
        if (c == null && store != null && store.hasCoordinates()) {
            c = new LatLon(store.lat, store.lon);
        }

        if (c != null) {
            String point = c.lon() + "," + c.lat();
            addLink(menu, "Яндекс.Карты", "https://yandex.ru/maps/?ll=" + point
                    + "&z=19&pt=" + point);
            addLink(menu, "2ГИС", "https://2gis.ru/?m="
                    + java.net.URLEncoder.encode(point, java.nio.charset.StandardCharsets.UTF_8)
                    + "%2F19");
        }

        if (menu.getComponentCount() > 0) {
            javax.swing.SwingUtilities.invokeLater(
                    () -> menu.show(anchor, 0, anchor.getHeight()));
        }
    }

    private void addLink(javax.swing.JPopupMenu menu, String title, String url) {
        javax.swing.JMenuItem item = newMenuItem(title);
        item.addActionListener(e -> {
            String error = org.openstreetmap.josm.tools.OpenBrowser.displayUrl(url);
            if (error != null) {
                hint.setText("Не удалось открыть браузер: " + error);
            }
        });
        menu.add(item);
    }

    /** Значок сети с ореолом в точке, где магазина в OSM ещё нет. */
    private void showStoreMarker(Store store) {
        MapView mv = MainApplication.getMap() == null ? null : MainApplication.getMap().mapView;
        if (mv == null || store == null || !store.hasCoordinates()) {
            return;
        }
        if (storeMarker != null) {
            storeMarker.cancel();
            storeMarker = null;
        }
        javax.swing.ImageIcon icon = chainIcon(iconFor(store.chainId), 22);
        StoreMarker marker = new StoreMarker(mv, new LatLon(store.lat, store.lon),
                icon, StoreMarker.colorFor(store.chainId));
        marker.setOnFinish(() -> {
            if (storeMarker == marker) {
                storeMarker = null;
            }
        });
        storeMarker = marker;
        mv.addTemporaryLayer(marker);
        marker.start();
    }

    /** Двухцветная вспышка поверх объекта: не меняет выделение и не двигает карту. */
    private void flash(OsmPrimitive p) {
        MapView mv = MainApplication.getMap() == null ? null : MainApplication.getMap().mapView;
        if (p == null || mv == null) {
            return;
        }
        clearFlash();
        FlashMarker marker = new FlashMarker(mv, p);
        marker.setOnFinish(() -> {
            if (flashMarker == marker) {
                flashMarker = null;
            }
        });
        flashMarker = marker;
        mv.addTemporaryLayer(marker);
        marker.start();
    }

    private void clearFlash() {
        if (flashMarker != null) {
            flashMarker.cancel();
            flashMarker = null;
        }
    }

    private static DataSet editDataSet() {
        return MainApplication.getLayerManager().getEditDataSet();
    }

    private static boolean isOsmRef(String ref) {
        return ref != null && (ref.startsWith("node/") || ref.startsWith("way/")
                || ref.startsWith("rel/"));
    }

    /** Открывает объект OSM на osm.org. */
    private void openOsm(String ref) {
        if (!isOsmRef(ref)) {
            return;
        }
        String error = org.openstreetmap.josm.tools.OpenBrowser.displayUrl(
                "https://www.openstreetmap.org/" + ref);
        if (error != null) {
            hint.setText("Не удалось открыть браузер: " + error);
        }
    }

    /**
     * Открывает Яндекс.Карты со слоем панорам у магазина (как букмарклет).
     *
     * <p>Смотреть карту можно, но брать из неё данные нельзя: по правилам OSM
     * использовать разрешено только фотографии панорам — без подложки,
     * адресных меток и спутниковых снимков.
     */
    private void openPanorama(ReviewTableModel.Row row) {
        if (row == null || row.match == null) {
            return;
        }
        LatLon c = null;
        if (row.match.primitive != null) {
            c = row.match.primitive.getBBox().getCenter();
        }
        if (c == null && row.match.guess != null) {
            c = row.match.guess.point;
        }
        if (c == null && row.store != null && row.store.hasCoordinates()) {
            c = new LatLon(row.store.lat, row.store.lon);
        }
        if (c == null) {
            return;
        }
        String point = String.format(java.util.Locale.ROOT, "%.6f,%.6f", c.lon(), c.lat());
        // Как в букмарклете: спутник + слой панорам, центр на магазине.
        // Карта нужна только чтобы дойти до панорамы, данные с неё не берём.
        String url = "https://yandex.ru/maps/?l=sat%2Cskl%2Cstv%2Csta&ll=" + point + "&z=18";
        String error = org.openstreetmap.josm.tools.OpenBrowser.displayUrl(url);
        if (error != null) {
            hint.setText("Не удалось открыть браузер: " + error);
        }
    }

    // ------------------------------------------------------------------
    // вспомогательное
    // ------------------------------------------------------------------

    private final class DetailListener implements ReviewDetailPanel.Listener {
        @Override
        public void onAccept(ReviewTableModel.Row row) {
            applyRow(row);
        }

        @Override
        public void onPlace(ReviewTableModel.Row row) {
            placeAtGuess(row);
        }

        @Override
        public void onSkip(ReviewTableModel.Row row) {
            skipRow(row);
        }

        @Override
        public void onNavigate(int delta) {
            moveSelection(delta);
        }

        @Override
        public void onShow(ReviewTableModel.Row row) {
            showOnMap(row);
        }

        @Override
        public void onPanorama(ReviewTableModel.Row row) {
            openPanorama(row);
        }

        @Override
        public void onClose(ReviewTableModel.Row row) {
            applyRow(row);
        }

        @Override
        public void onLinks(ReviewTableModel.Row row, java.awt.Component anchor) {
            showLinkMenu(row, anchor);
        }
    }

    /** Кнопка «Пан.» в строке таблицы. Клик обрабатывается слушателем таблицы. */
    private static final class PanoRenderer extends javax.swing.JButton
            implements javax.swing.table.TableCellRenderer {

        PanoRenderer() {
            super(org.openstreetmap.josm.tools.ImageProvider.get("panoramas"));
            setMargin(new java.awt.Insets(0, 2, 0, 2));
            setFocusable(false);
            setToolTipText("Открыть панорамы у этого магазина");
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            return this;
        }
    }

    /** Ссылка на объект OSM: синяя и с подсказкой, если id настоящий. */
    private static final class RefRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            boolean link = !isSelected && isOsmRef(String.valueOf(value));
            c.setForeground(isSelected ? t.getSelectionForeground()
                    : link ? BLUE : t.getForeground());
            setToolTipText(link ? "Открыть объект на osm.org" : null);
            return c;
        }
    }

    /** Красит статус по смыслу. */
    private final class StatusRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            c.setForeground(isSelected ? t.getSelectionForeground() : t.getForeground());
            if (!isSelected && column == 1) {
                ReviewTableModel.Row r = model.getRow(t.convertRowIndexToModel(row));
                if (r != null && r.match != null) {
                    if (r.skipped) {
                        c.setForeground(java.awt.Color.GRAY);
                    } else if (ReviewTableModel.isCreated(r)) {
                        c.setForeground(BLUE);
                    } else {
                        switch (r.match.status) {
                        case MISSING:
                            c.setForeground(r.match.creatable ? RED : ORANGE);
                            break;
                        case DIFF:
                            c.setForeground(ORANGE);
                            break;
                        case BAD:
                            c.setForeground(RED);
                            break;
                        case OK:
                            c.setForeground(GREEN);
                            break;
                        case ORPHAN:
                            c.setForeground(VIOLET);
                            break;
                        case NO_DATA:
                            c.setForeground(java.awt.Color.GRAY);
                            break;
                        default:
                            break;
                        }
                    }
                }
            }
            return c;
        }
    }

    /**
     * Пункт меню «Данные → Проверить сетевые магазины».
     */
    public static final class CheckAction extends JosmAction {
        private final transient ReviewPanel panel;

        CheckAction(ReviewPanel panel) {
            super("Проверить сетевые магазины", "chainpoi",
                    "Запросить магазины сети для видимой области",
                    Shortcut.registerShortcut("tools:chainpoi:check",
                            "Инструменты: проверить сетевые магазины",
                            KeyEvent.VK_F9, Shortcut.CTRL_SHIFT), true);
            this.panel = panel;
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            panel.showDialog();
            panel.checkArea();
        }
    }
}
