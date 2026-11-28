package org.openstreetmap.josm.plugins.chainpoi;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.util.List;

import javax.swing.Timer;

import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.BBox;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.gui.layer.MapViewPaintable;

/**
 * Двухцветная вспышка поверх объекта: оранжевый ↔ синий.
 *
 * <p>Не меняет выделение и не двигает карту. Через 3 секунды снимается сам.
 */
final class FlashMarker implements MapViewPaintable {

    private static final int DURATION_MS = 3000;
    private static final int FRAME_MS = 80;
    private static final Color A = new Color(0xF0, 0x8A, 0x00);
    private static final Color B = new Color(0x1B, 0x5E, 0x9A);

    private final MapView mv;
    private final OsmPrimitive primitive;
    private final long start = System.currentTimeMillis();
    private final Timer timer;
    private Runnable onFinish;

    FlashMarker(MapView mv, OsmPrimitive primitive) {
        this.mv = mv;
        this.primitive = primitive;
        this.timer = new Timer(FRAME_MS, e -> {
            if (System.currentTimeMillis() - start >= DURATION_MS) {
                finish();
            } else {
                mv.repaint();
            }
        });
        timer.setRepeats(true);
    }

    void setOnFinish(Runnable onFinish) {
        this.onFinish = onFinish;
    }

    void start() {
        timer.start();
    }

    void cancel() {
        timer.stop();
        mv.removeTemporaryLayer(this);
    }

    private void finish() {
        cancel();
        if (onFinish != null) {
            onFinish.run();
        }
    }

    @Override
    public void paint(Graphics2D g0, MapView view, Bounds bbox) {
        long age = System.currentTimeMillis() - start;
        if (age >= DURATION_MS || primitive == null) {
            return;
        }
        double progress = age / (double) DURATION_MS;
        double fade = 1 - progress;
        boolean second = (age / 250) % 2 == 1;
        Color base = second ? B : A;
        int alpha = (int) Math.round(90 + 165 * fade);

        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(),
                Math.min(255, alpha)));
        g.setStroke(new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

        try {
            if (primitive instanceof Node) {
                Point p = view.getPoint(((Node) primitive).getCoor());
                if (p != null) {
                    for (int r : new int[] {8, 14, 20}) {
                        g.draw(new Ellipse2D.Double(p.x - r, p.y - r, r * 2.0, r * 2.0));
                    }
                }
            } else if (primitive instanceof Way) {
                List<Node> nodes = ((Way) primitive).getNodes();
                Node prev = null;
                for (Node n : nodes) {
                    if (prev != null) {
                        line(g, view, prev, n);
                    }
                    prev = n;
                }
                if (((Way) primitive).isClosed() && !nodes.isEmpty()) {
                    line(g, view, nodes.get(nodes.size() - 1), nodes.get(0));
                }
            } else if (primitive instanceof Relation) {
                BBox b = primitive.getBBox();
                Point p1 = view.getPoint(new LatLon(b.getMinLat(), b.getMinLon()));
                Point p2 = view.getPoint(new LatLon(b.getMaxLat(), b.getMaxLon()));
                if (p1 != null && p2 != null) {
                    g.drawRect(Math.min(p1.x, p2.x), Math.min(p1.y, p2.y),
                            Math.abs(p2.x - p1.x), Math.abs(p2.y - p1.y));
                }
            }
        } catch (RuntimeException ignored) {
            // геометрия могла измениться во время вспышки
        }
        g.dispose();
    }

    private static void line(Graphics2D g, MapView view, Node a, Node b) {
        Point p = view.getPoint(a.getCoor());
        Point q = view.getPoint(b.getCoor());
        if (p != null && q != null) {
            g.drawLine(p.x, p.y, q.x, q.y);
        }
    }
}
