package org.openstreetmap.josm.plugins.chainpoi;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.event.TableModelEvent;
import javax.swing.table.AbstractTableModel;

import org.openstreetmap.josm.data.osm.DataSet;

/**
 * Подробности по выбранному магазину: что не так и что будет изменено.
 */
public class ReviewDetailPanel extends JPanel {

    /** Действия, которые панель просит выполнить у родителя. */
    public interface Listener {
        void onAccept(ReviewTableModel.Row row);

        /** Создать точку в предполагаемом месте по адресу. */
        void onPlace(ReviewTableModel.Row row);

        void onSkip(ReviewTableModel.Row row);

        void onNavigate(int delta);

        void onShow(ReviewTableModel.Row row);

        void onPanorama(ReviewTableModel.Row row);

        void onClose(ReviewTableModel.Row row);

        void onLinks(ReviewTableModel.Row row, java.awt.Component anchor);
    }

    private final transient Listener listener;
    private final JLabel title = new JLabel(" ");
    private final JLabel codeLink = new JLabel();
    private final JLabel suffix = new JLabel(" ");
    private final JLabel info = new JLabel(" ");
    private final JLabel note = new JLabel(" ");
    private final JLabel warnings = new JLabel(" ");
    private final DiffModel diffModel = new DiffModel();
    private final JTable diffTable = new JTable(diffModel);
    private final JLabel noDiffs = new JLabel("Расхождений нет");
    private static final String CARD_TABLE = "table";
    private static final String CARD_NONE = "none";
    private transient java.awt.CardLayout diffCards;
    private transient JPanel diffArea;
    private final JButton prev = new JButton("◀");
    private final JButton next = new JButton("▶");
    private final JButton accept = new JButton("Принять");
    private final JButton place = new JButton("Поставить точку");
    private final JButton skip = new JButton("Пропустить");
    private final JButton show = new JButton("Карта");
    private final JButton panorama = new JButton("Панорамы",
            org.openstreetmap.josm.tools.ImageProvider.get("panoramas"));
    private final JButton close = new JButton("Закрылся");

    private ReviewTableModel.Row row;

    public ReviewDetailPanel(Listener listener) {
        super(new BorderLayout(0, 2));
        this.listener = listener;
        setBorder(BorderFactory.createEmptyBorder(4, 4, 0, 4));

        title.setFont(title.getFont().deriveFont(Font.BOLD));
        info.setFont(info.getFont().deriveFont(Font.PLAIN, info.getFont().getSize2D() - 1f));

        JPanel head = new JPanel();
        head.setLayout(new javax.swing.BoxLayout(head, javax.swing.BoxLayout.Y_AXIS));
        title.setAlignmentX(0f);
        info.setAlignmentX(0f);
        note.setAlignmentX(0f);
        warnings.setAlignmentX(0f);

        JPanel titleLine = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        titleLine.setOpaque(false);
        titleLine.setAlignmentX(0f);
        codeLink.setFont(title.getFont());
        codeLink.setForeground(new java.awt.Color(0x1B, 0x5E, 0x9A));
        codeLink.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        codeLink.setToolTipText("Ссылки на этот магазин");
        codeLink.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (row != null && javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                    listener.onLinks(row, codeLink);
                }
            }
        });
        suffix.setFont(title.getFont());
        titleLine.add(title);
        titleLine.add(codeLink);
        titleLine.add(suffix);
        head.add(titleLine);
        head.add(info);
        note.setFont(note.getFont().deriveFont(Font.PLAIN, note.getFont().getSize2D() - 2f));
        note.setForeground(new java.awt.Color(0x66, 0x66, 0x66));
        head.add(note);
        head.add(warnings);
        add(head, BorderLayout.NORTH);

        diffTable.setTableHeader(null);
        diffTable.setRowHeight(18);
        diffTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        diffTable.getColumnModel().getColumn(0).setMaxWidth(26);
        diffTable.getColumnModel().getColumn(1).setPreferredWidth(105);
        JScrollPane scroll = new JScrollPane(diffTable);
        scroll.setPreferredSize(new Dimension(100, 100));
        scroll.setMinimumSize(new Dimension(60, 60));
        noDiffs.setForeground(java.awt.Color.GRAY);
        diffCards = new java.awt.CardLayout();
        JPanel diffArea = new JPanel(diffCards);
        diffArea.add(scroll, CARD_TABLE);
        diffArea.add(noDiffs, CARD_NONE);
        add(diffArea, BorderLayout.CENTER);
        this.diffArea = diffArea;

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        buttons.add(prev);
        buttons.add(next);
        buttons.add(accept);
        buttons.add(place);
        buttons.add(skip);
        buttons.add(show);
        buttons.add(panorama);
        buttons.add(close);
        add(buttons, BorderLayout.SOUTH);

        prev.setToolTipText("Предыдущий объект");
        next.setToolTipText("Следующий объект");
        accept.setToolTipText("Применить отмеченные изменения к этому объекту");
        place.setToolTipText("Создать точку в месте, найденном по адресу (проверьте по панорамам)");
        skip.setToolTipText("Не менять этот объект");
        show.setToolTipText("Подсветить объект на карте, не сдвигая её");
        close.setToolTipText("Отметить магазин закрытым: shop → disused:shop");

        panorama.setToolTipText("Открыть панорамы у этого магазина");
        panorama.setPreferredSize(new java.awt.Dimension(104, 24));
        prev.setPreferredSize(new java.awt.Dimension(36, 24));
        next.setPreferredSize(new java.awt.Dimension(36, 24));
        accept.setPreferredSize(new java.awt.Dimension(92, 24));
        place.setPreferredSize(new java.awt.Dimension(116, 24));
        skip.setPreferredSize(new java.awt.Dimension(100, 24));
        show.setPreferredSize(new java.awt.Dimension(72, 24));
        close.setPreferredSize(new java.awt.Dimension(92, 24));
        java.awt.Insets same = new java.awt.Insets(1, 4, 1, 4);
        prev.setMargin(same);
        next.setMargin(same);
        accept.setMargin(same);
        place.setMargin(same);
        skip.setMargin(same);
        show.setMargin(same);
        panorama.setMargin(same);
        close.setMargin(same);

        prev.addActionListener(e -> fireNavigate(-1));
        next.addActionListener(e -> fireNavigate(1));
        accept.addActionListener(e -> {
            if (row != null && row.match.canApply()) {
                listener.onAccept(row);
            }
        });
        place.addActionListener(e -> {
            if (row != null) {
                listener.onPlace(row);
            }
        });
        skip.addActionListener(e -> {
            if (row != null) {
                listener.onSkip(row);
            }
        });
        show.addActionListener(e -> {
            if (row != null) {
                listener.onShow(row);
            }
        });
        panorama.addActionListener(e -> {
            if (row != null) {
                listener.onPanorama(row);
            }
        });

        close.addActionListener(e -> {
            if (row != null) {
                listener.onClose(row);
            }
        });
        diffModel.addTableModelListener(e -> {
            if (e.getType() == TableModelEvent.UPDATE) {
                accept.setEnabled(row != null && row.match.canApply() && hasAccepted());
            }
        });

        clear();
    }

    public void setRow(ReviewTableModel.Row row, DataSet ds) {
        this.row = row;
        if (row == null || row.match == null) {
            clear();
            return;
        }
        Match m = row.match;
        title.setText(row.title());
        String code = row.store != null && row.store.code != null ? row.store.code.trim() : "";
        if (!code.isEmpty()) {
            codeLink.setText("<html><u>&nbsp;· " + escape(code) + "</u></html>");
            codeLink.setVisible(true);
        } else {
            codeLink.setText("");
            codeLink.setVisible(false);
        }
        String tail = "";
        if (m.status == Match.Status.OTHER_FORMAT && m.primitive != null) {
            String osmName = m.primitive.get("name");
            if (osmName != null && !osmName.isEmpty()) {
                tail = " → «" + osmName + "» в OSM";
            }
        }
        suffix.setText(tail);
        suffix.setVisible(!tail.isEmpty());

        StringBuilder sb = new StringBuilder(row.address());
        String ref = ReviewTableModel.ref(m.primitive);
        if (!ref.isEmpty()) {
            if (sb.length() > 0) {
                sb.append("   ·   ");
            }
            sb.append("OSM: ").append(ref);
            if (m.distance >= 0) {
                sb.append(", ").append(Math.round(m.distance)).append(" м");
            }
        } else if (m.status == Match.Status.MISSING) {
            if (sb.length() > 0) {
                sb.append("   ·   ");
            }
            sb.append("в OSM не найден");
        }
        if (m.status == Match.Status.OTHER_FORMAT && m.primitive != null) {
            String osmName = m.primitive.get("name");
            sb.append('\n').append("в OSM: name=")
                    .append(osmName == null || osmName.isEmpty() ? "—" : osmName);
            String shop = m.primitive.get("shop");
            if (shop != null && !shop.isEmpty()) {
                sb.append(", shop=").append(shop);
            }
        }
        if (row.store != null && !row.store.hasCoordinates()) {
            sb.append('\n').append("у сети нет координат");
            if (m.guess == null) {
                sb.append('\n').append("адрес в OSM не найден — поставьте точку вручную");
            } else if (m.guess.confidence == AddressGeocoder.Confidence.STREET) {
                AddressTags want = AddressTags.parseLoose(row.store.address);
                String missing = want == null || want.display().isEmpty()
                        ? row.store.address : want.display();
                sb.append('\n').append(m.guess.label())
                        .append(" — не хватает здания: ").append(missing)
                        .append('\n').append("загрузите или нарисуйте его и перепроверьте");
            } else {
                sb.append('\n').append("предположительно здесь: ").append(m.guess.label());
                String ref2 = ReviewTableModel.ref(m.guess.anchor);
                if (!ref2.isEmpty()) {
                    sb.append(" (").append(ref2).append(')');
                }
            }
        }
        if (row.store != null && ds != null) {
            AddressTags hint = Matcher.addressHint(row.store, ds);
            if (hint != null && hint.street != null) {
                sb.append('\n').append("по зданию: ").append(hint.street);
                if (hint.housenumber != null) {
                    sb.append(", ").append(hint.housenumber);
                }
            }
        }
        String branch = m.primitive == null ? null : m.primitive.get("branch");
        if (branch != null && !branch.isEmpty()) {
            sb.append('\n').append("branch: ").append(branch);
        }
        info.setText("<html><body style='width:320px'>"
                + escape(sb.toString()).replace("\n", "<br>") + "</body></html>");

        Profile profile = row.store != null ? Profiles.get(row.store.chainId)
                : (m.primitive != null ? Profiles.find(m.primitive) : null);
        String noteText = profile == null ? null : profile.note;
        if (noteText == null) {
            note.setText(" ");
            note.setVisible(false);
        } else {
            note.setText("<html><body style='width:320px'>" + escape(noteText) + "</body></html>");
            note.setVisible(true);
        }

        if (m.warnings.isEmpty()) {
            warnings.setText(" ");
        } else {
            warnings.setText("<html><body style='width:300px;color:#b35c00'>"
                    + escape(String.join("; ", m.warnings)) + "</body></html>");
        }

        boolean showDiffCheckbox = m.status == Match.Status.DIFF || m.status == Match.Status.BAD
                || (m.status == Match.Status.OTHER_FORMAT && !m.diffs.isEmpty());
        List<FieldDiff> fields = displayDiffs(row);
        diffModel.set(fields, showDiffCheckbox, !row.applied.isEmpty());
        boolean hasFields = !fields.isEmpty();
        diffCards.show(diffArea, hasFields ? CARD_TABLE : CARD_NONE);
        if (m.status == Match.Status.OK) {
            noDiffs.setText("Все теги совпадают");
        } else if (m.status == Match.Status.NO_DATA) {
            noDiffs.setText("Данных сети нет — сверять нечего");
        } else if (m.status == Match.Status.OTHER_FORMAT) {
            noDiffs.setText("Часы работы не указаны");
        } else {
            noDiffs.setText("Нечего показывать");
        }
        boolean canPlace = m.status == Match.Status.MISSING && !m.creatable
                && m.guess != null && m.guess.precise();
        place.setVisible(canPlace);
        accept.setVisible(!canPlace && m.status != Match.Status.ORPHAN
                && m.status != Match.Status.NO_DATA);
        accept.setEnabled(m.canApply() && hasAccepted());
        close.setVisible(m.status == Match.Status.ORPHAN);
        skip.setEnabled(m.status != Match.Status.OK);
        boolean located = m.primitive != null || m.guess != null
                || (row.store != null && row.store.hasCoordinates());
        show.setEnabled(located);
        panorama.setEnabled(located);
        revalidate();
        repaint();
    }

    public void clear() {
        row = null;
        title.setText("Магазин не выбран");
        codeLink.setVisible(false);
        suffix.setText(" ");
        suffix.setVisible(false);
        info.setText("Выберите строку в таблице");
        note.setText(" ");
        note.setVisible(false);
        warnings.setText(" ");
        diffModel.set(new ArrayList<>(), false, false);
        diffCards.show(diffArea, CARD_NONE);
        noDiffs.setText("Выберите строку в таблице");
        accept.setEnabled(false);
        place.setVisible(false);
        skip.setEnabled(false);
        show.setEnabled(false);
        panorama.setEnabled(false);
        close.setVisible(false);
    }

    private boolean hasAccepted() {
        if (row == null || row.match == null) {
            return false;
        }
        if (row.match.status == Match.Status.MISSING) {
            return true;
        }
        for (FieldDiff d : row.match.diffs) {
            if (d.accepted) {
                return true;
            }
        }
        return false;
    }

    private static List<FieldDiff> displayDiffs(ReviewTableModel.Row row) {
        List<FieldDiff> out = new ArrayList<>();
        Match m = row.match;
        if (row.applied != null && !row.applied.isEmpty()) {
            out.addAll(row.applied);
            return out;
        }
        if (m.status == Match.Status.MISSING && row.store != null) {
            for (Map.Entry<String, String> e : Matcher.tagsForCreate(row.store).entrySet()) {
                out.add(new FieldDiff(e.getKey(), null, e.getValue(), FieldDiff.Kind.MISSING));
            }
        } else if (m.status == Match.Status.ORPHAN && m.primitive != null) {
            out.add(new FieldDiff("shop", m.primitive.get("shop"), null, FieldDiff.Kind.DIFFERENT));
        } else if (m.status == Match.Status.OTHER_FORMAT) {
            if (!m.diffs.isEmpty()) {
                out.addAll(m.diffs);
            } else if (row.store != null && m.primitive != null) {
                String chainHours = row.store.tags.get("opening_hours");
                if (chainHours != null && !chainHours.trim().isEmpty()) {
                    FieldDiff same = new FieldDiff("opening_hours",
                            m.primitive.get("opening_hours"), chainHours, FieldDiff.Kind.DIFFERENT);
                    same.accepted = false;
                    out.add(same);
                }
            }
        } else {
            out.addAll(m.diffs);
        }
        return out;
    }

    private void fireNavigate(int delta) {
        listener.onNavigate(delta);
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Список полей: галочка, ключ, значение в OSM, значение у сети. */
    private static final class DiffModel extends AbstractTableModel {

        private static final String[] COLUMNS = {"", "поле", "в OSM", "у сети"};
        private List<FieldDiff> rows = new ArrayList<>();
        private boolean editable;
        /** Значения уже применены: старое значение в OSM зачёркнуто. */
        private boolean applied;

        void set(List<FieldDiff> list, boolean editable, boolean applied) {
            this.rows = list == null ? new ArrayList<>() : list;
            this.editable = editable;
            this.applied = applied;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return editable && columnIndex == 0;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            FieldDiff d = rows.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return d.accepted;
                case 1:
                    return d.key;
                case 2:
                    if (applied && d.osmValue != null) {
                        return "<html><strike>" + escape(d.osmText()) + "</strike></html>";
                    }
                    return d.osmText();
                default:
                    return d.chainText();
            }
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int columnIndex) {
            if (columnIndex == 0) {
                rows.get(rowIndex).accepted = Boolean.TRUE.equals(value);
                fireTableCellUpdated(rowIndex, columnIndex);
            }
        }
    }
}
