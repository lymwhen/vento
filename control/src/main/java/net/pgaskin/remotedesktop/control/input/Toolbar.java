// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A floating toolbar over the desktop: collapsed to one mode icon, expanding
 * into a row or column of buttons, draggable along and between the four edges.
 *
 * <p>This class is the <em>model</em> and draws nothing: the view asks for
 * {@link #items()} and paints them.
 *
 * <p><b>It does not inset the desktop.</b> The picture runs underneath and the
 * pointer can reach the pixels behind it, which is the floating info bar's
 * bargain and the reason a drawer is expected to fade it as the pointer nears.
 */
public final class Toolbar implements TouchRouter.Claim {

    public enum Edge {
        LEFT, RIGHT, TOP, BOTTOM;

        public static Edge parse(String value) {
            final String v = value == null ? "" : value.trim();
            for (Edge e : values()) {
                if (e.name().equalsIgnoreCase(v)) {
                    return e;
                }
            }
            return RIGHT;
        }

        public String value() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * One button. {@code name} is the host's word (this package says nothing
     * about what any of them mean, as it says nothing about what a tap region
     * means), and {@code icon} names a glyph the renderer may know.
     */
    public record Item(String name, String icon) {
    }

    public interface Listener {
        void toolbarChanged();

        /** A button was released on the item it started on. */
        void toolbarAction(String name);

        /**
         * The toolbar was dragged and let go of, at this fraction of the band
         * it may occupy. Called on the release rather than on every move, since
         * what a host does with it is write it down.
         */
        default void toolbarMoved(float fraction) {
        }

        /** The toolbar was dragged to another edge. */
        default void toolbarEdgeChanged(Edge edge) {
        }
    }

    /** One target, in view pixels. */
    public record Bounds(Item item, float left, float top, float right, float bottom) {
        public boolean contains(float x, float y) {
            return x >= left && x < right && y >= top && y < bottom;
        }

        public float width() {
            return right - left;
        }

        public float height() {
            return bottom - top;
        }

        public float centreX() {
            return (left + right) / 2.0f;
        }

        public float centreY() {
            return (top + bottom) / 2.0f;
        }
    }

    private final Config cfg;
    private Listener listener;

    private List<Item> defs = List.of();
    private final List<Bounds> items = new ArrayList<>();
    private final Set<String> active = new LinkedHashSet<>();

    private int viewW, viewH;
    private float insetLeft, insetTop, insetRight, insetBottom;
    private boolean visible;
    private boolean collapsed;
    private Edge edge = Edge.LEFT;

    /** Where the toolbar sits along its edge, 0 at the start. */
    private float fraction = 0.30f;

    private static final int NONE = Integer.MIN_VALUE;

    private int activeId = NONE;
    private Item activeItem;
    private boolean dragging;
    private float pressX, pressY, pressLeft, pressTop;
    private float dragLeft, dragTop;
    private long spare;         // extra fingers: claimed so they cannot reach the pad, then ignored

    public Toolbar(Config cfg) {
        this.cfg = cfg;
    }

    /**
     * The standard controls, in the order a column of them reads; what each one
     * does is up to the host.
     */
    public static List<Item> standard() {
        return List.of(
                new Item(TapRegions.DISCONNECT, "disconnect"),
                new Item(TapRegions.INFORMATION, "info"),
                new Item(TapRegions.KEYBOARD, "keyboard"));
    }

    /**
     * The session toolbar: the mode switch, keyboard, pan mode and the existing
     * information/disconnect controls.
     */
    public static List<Item> session() {
        return List.of(
                new Item(TapRegions.MODE, "mode"),
                new Item(TapRegions.KEYBOARD, "keyboard"),
                new Item(TapRegions.PAN_MODE, "joystick"),
                new Item(TapRegions.INFORMATION, "info"),
                new Item(TapRegions.DISCONNECT, "disconnect"));
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /**
     * Which buttons there are. A shorter list is how a session that cannot do
     * something offers three buttons rather than four greyed ones.
     */
    public void setItems(List<Item> defs) {
        if (this.defs.equals(defs)) {
            return;   // a press under the finger is not to be cancelled for nothing
        }
        this.defs = List.copyOf(defs);
        release();
        layout();
        changed();
    }

    public void setViewSize(int w, int h) {
        if (w == viewW && h == viewH) {
            return;
        }
        viewW = w;
        viewH = h;
        if (dragging) {
            clampDrag();
        }
        layout();
        changed();
    }

    /**
     * What the toolbar may not sit in: the window's edges and whatever covers
     * the bottom (in practice the extension keyboard).
     */
    public void setInsets(float left, float top, float bottom) {
        setInsets(left, top, 0, bottom);
    }

    public void setInsets(float left, float top, float right, float bottom) {
        if (left == insetLeft && top == insetTop
                && right == insetRight && bottom == insetBottom) {
            return;
        }
        insetLeft = left;
        insetTop = top;
        insetRight = right;
        insetBottom = bottom;
        if (dragging) {
            clampDrag();
        }
        layout();
        changed();
    }

    public boolean visible() {
        return visible;
    }

    /** Which edge the toolbar is attached to. */
    public void setEdge(Edge e) {
        final Edge next = e == null ? Edge.RIGHT : e;
        if (edge == next) {
            return;
        }
        edge = next;
        release();
        layout();
        changed();
    }

    public Edge edge() {
        return edge;
    }

    public void setRightEdge(boolean right) {
        setEdge(right ? Edge.RIGHT : Edge.LEFT);
    }

    public boolean rightEdge() {
        return edge == Edge.RIGHT;
    }

    /** The toolbar starts as a single mode icon and expands into the menu. */
    public void setCollapsed(boolean collapsed) {
        if (this.collapsed == collapsed) {
            return;
        }
        release();
        collapseAroundCentre(collapsed);
        changed();
    }

    public boolean collapsed() {
        return collapsed;
    }

    public boolean expanded() {
        return visible && !collapsed;
    }

    public void collapse() {
        setCollapsed(true);
    }

    public void expand() {
        setCollapsed(false);
    }

    public boolean contains(float x, float y) {
        return visible && !defs.isEmpty()
                && x >= left() && x < right() && y >= top() && y < bottom();
    }

    public void setVisible(boolean v) {
        if (visible == v) {
            return;
        }
        visible = v;
        if (!visible) {
            release();
        }
        changed();
    }

    /**
     * Mark a button as showing something that is on right now (the keyboard is
     * up, the pan control is in origin mode), so that it can be drawn the way
     * the info bar draws an armed modifier. Which of them have a state at all
     * is up to the host, as their names are.
     */
    public void setActive(String name, boolean on) {
        if (on ? active.add(name) : active.remove(name)) {
            changed();
        }
    }

    public boolean active(Item item) {
        return item != null && active.contains(item.name());
    }

    /** Where the toolbar sits along its edge, for a host that remembers it. */
    public float position() {
        return fraction;
    }

    public void setPosition(float f) {
        fraction = clamp(f, 0, 1);
        layout();
        changed();
    }

    // ---- what the view draws ----------------------------------------------

    public List<Bounds> items() {
        return items;
    }

    /** The item under a finger right now, for drawing it pressed. */
    public Item pressedItem() {
        return dragging ? null : activeItem;
    }

    /** True while a finger is on the toolbar, dragging it or not. */
    public boolean touched() {
        return activeId != NONE;
    }

    public boolean dragging() {
        return dragging;
    }

    public float left() {
        if (dragging) {
            return dragLeft;
        }
        return switch (edge) {
            case LEFT -> insetLeft;
            case RIGHT -> viewW - insetRight - width();
            case TOP, BOTTOM -> insetLeft + fraction * band();
        };
    }

    public float right() {
        return left() + width();
    }

    public float top() {
        if (dragging) {
            return dragTop;
        }
        return switch (edge) {
            case TOP -> insetTop;
            case BOTTOM -> viewH - insetBottom - height();
            case LEFT, RIGHT -> insetTop + fraction * band();
        };
    }

    public float bottom() {
        return top() + height();
    }

    /** The whole toolbar. Zero while there is nothing in it. */
    public float width() {
        if (defs.isEmpty()) {
            return 0;
        }
        return edge == Edge.TOP || edge == Edge.BOTTOM ? along() : cross();
    }

    public float height() {
        if (defs.isEmpty()) {
            return 0;
        }
        return edge == Edge.TOP || edge == Edge.BOTTOM ? cross() : along();
    }

    private float along() {
        return collapsed ? cfg.toolbarButtonPx : defs.size() * cfg.toolbarButtonPx;
    }

    /**
     * Collapse or expand around the toolbar's centre along its edge, clamped
     * to the band when the centre is too close to an end to stay symmetric.
     */
    private void collapseAroundCentre(boolean next) {
        final boolean horizontal = edge == Edge.TOP || edge == Edge.BOTTOM;
        final float oldAlong = along();
        final float start = horizontal ? left() : top();
        final float centre = start + oldAlong / 2.0f;
        collapsed = next;
        if (!defs.isEmpty() && viewW > 0 && viewH > 0) {
            final float avail = horizontal
                    ? viewW - insetLeft - insetRight
                    : viewH - insetTop - insetBottom;
            final float newAlong = along();
            final float band = Math.max(0, avail - newAlong);
            final float insetStart = horizontal ? insetLeft : insetTop;
            fraction = band <= 0 ? 0
                    : clamp((centre - newAlong / 2.0f - insetStart) / band, 0, 1);
        }
        layout();
    }

    private float cross() {
        return collapsed
                ? Math.max(0, cfg.toolbarButtonPx - 2 * cfg.toolbarCollapsedPaddingPx)
                : cfg.toolbarButtonPx;
    }

    private List<Item> visibleDefs() {
        if (!collapsed) {
            return defs;
        }
        return defs.isEmpty() ? List.of() : List.of(defs.get(0));
    }

    // ---- layout ------------------------------------------------------------

    /** How much room there is to move the toolbar in, which may be none. */
    private float band() {
        if (edge == Edge.TOP || edge == Edge.BOTTOM) {
            return Math.max(0, viewW - insetLeft - insetRight - width());
        }
        return Math.max(0, viewH - insetTop - insetBottom - height());
    }

    private void layout() {
        items.clear();
        if (viewW <= 0 || viewH <= 0 || defs.isEmpty()) {
            return;
        }
        final float l = left(), t = top();
        float x = l, y = t;
        final boolean horizontal = edge == Edge.TOP || edge == Edge.BOTTOM;
        final float across = cross();
        for (Item d : visibleDefs()) {
            if (horizontal) {
                items.add(new Bounds(d, x, y, x + cfg.toolbarButtonPx, y + across));
                x += cfg.toolbarButtonPx;
            } else {
                items.add(new Bounds(d, x, y, x + across, y + cfg.toolbarButtonPx));
                y += cfg.toolbarButtonPx;
            }
        }
    }

    // ---- TouchRouter.Claim -------------------------------------------------

    @Override
    public boolean claimTouch(int id, float x, float y, long t) {
        if (!visible || defs.isEmpty()
                || x < left() || x >= right() || y < top() || y >= bottom()) {
            return false;
        }
        if (activeId != NONE) {
            // A second finger on the toolbar: claimed so it cannot reach the
            // touchpad behind it, and then ignored.
            spare |= bit(id);
            return true;
        }
        activeId = id;
        activeItem = itemAt(x, y);
        pressX = x;
        pressY = y;
        pressLeft = left();
        pressTop = top();
        dragLeft = pressLeft;
        dragTop = pressTop;
        // A press is a button press until it travels past the slop; see
        // claimMoved. There is no separate drag handle any more.
        dragging = false;
        changed();
        return true;
    }

    @Override
    public void claimMoved(int id, float x, float y, long t) {
        if (id != activeId) {
            return;
        }
        if (!dragging && (Math.abs(x - pressX) > cfg.toolbarDragSlopPx
                || Math.abs(y - pressY) > cfg.toolbarDragSlopPx)) {
            dragging = true;
            activeItem = null;  // it is a drag now, and the button does not fire
        }
        if (dragging) {
            dragLeft = pressLeft + (x - pressX);
            dragTop = pressTop + (y - pressY);
            clampDrag();
            layout();
            changed();
        }
    }

    @Override
    public void claimEnded(int id, float x, float y, long t) {
        if (spare != 0 && (spare & bit(id)) != 0) {
            spare &= ~bit(id);
            return;
        }
        if (id != activeId) {
            return;
        }
        final Item item = activeItem;
        final boolean wasDragging = dragging;
        activeId = NONE;
        activeItem = null;
        dragging = false;

        if (wasDragging) {
            snapToNearestEdge();
            if (listener != null) {
                listener.toolbarMoved(fraction);
            }
        } else if (item != null && item == itemAt(x, y)) {
            if (collapsed) {
                collapseAroundCentre(false);
            } else {
                if (listener != null) {
                    // Still on the button it started on, which is the extension row's
                    // rule and an ordinary click's: lifting somewhere else is how a
                    // mis-aimed button is abandoned.
                    listener.toolbarAction(item.name());
                }
                collapseAroundCentre(true);
            }
        }
        changed();
    }

    private void snapToNearestEdge() {
        final float centreX = dragLeft + width() / 2.0f;
        final float centreY = dragTop + height() / 2.0f;
        final float availL = insetLeft, availT = insetTop;
        final float availR = viewW - insetRight, availB = viewH - insetBottom;
        final float dl = Math.abs(centreX - availL);
        final float dr = Math.abs(availR - centreX);
        final float dt = Math.abs(centreY - availT);
        final float db = Math.abs(availB - centreY);
        final Edge was = edge;
        Edge nearest = edge;
        float best = switch (edge) {
            case LEFT -> dl;
            case RIGHT -> dr;
            case TOP -> dt;
            case BOTTOM -> db;
        };
        if (dl < best) {
            best = dl;
            nearest = Edge.LEFT;
        }
        if (dr < best) {
            best = dr;
            nearest = Edge.RIGHT;
        }
        if (dt < best) {
            best = dt;
            nearest = Edge.TOP;
        }
        if (db < best) {
            nearest = Edge.BOTTOM;
        }
        edge = nearest;
        final float b = band();
        if (edge == Edge.TOP || edge == Edge.BOTTOM) {
            fraction = b <= 0 ? 0
                    : clamp((centreX - width() / 2.0f - insetLeft) / b, 0, 1);
        } else {
            fraction = b <= 0 ? 0
                    : clamp((centreY - height() / 2.0f - insetTop) / b, 0, 1);
        }
        dragging = false;
        layout();
        if (nearest != was && listener != null) {
            listener.toolbarEdgeChanged(edge);
        }
    }

    private void clampDrag() {
        final float maxLeft = Math.max(insetLeft, viewW - insetRight - width());
        final float maxTop = Math.max(insetTop, viewH - insetBottom - height());
        dragLeft = clamp(dragLeft, insetLeft, maxLeft);
        dragTop = clamp(dragTop, insetTop, maxTop);
    }

    @Override
    public void claimCancelled(long t) {
        release();
        changed();
    }

    private void release() {
        activeId = NONE;
        activeItem = null;
        dragging = false;
        spare = 0;
    }

    private Item itemAt(float x, float y) {
        for (Bounds b : items) {
            if (b.contains(x, y)) {
                return b.item();
            }
        }
        return null;
    }

    private static long bit(int id) {
        return id >= 0 && id < 64 ? 1L << id : 0;
    }

    private void changed() {
        if (listener != null) {
            listener.toolbarChanged();
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
