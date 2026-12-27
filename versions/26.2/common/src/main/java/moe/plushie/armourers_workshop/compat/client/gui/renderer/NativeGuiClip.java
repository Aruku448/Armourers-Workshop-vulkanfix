package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.neoforged.neoforge.client.submit.RenderPhaseKeys;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Captures GUI clip shapes with deferred geometry, independent of framebuffer/backend state. */
public final class NativeGuiClip {
    private static final ThreadLocal<State> CURRENT = ThreadLocal.withInitial(State::new);
    private NativeGuiClip() {}

    private static final class State {
        final ArrayDeque<Shape> shapes = new ArrayDeque<>();
        final Matrix4f inverse;
        int drawOrder;
        int viewWidth, viewHeight;
        ScissorState previousScissor;
        float scaleX, scaleY;

        final boolean active;

        State() {
            inverse = new Matrix4f();
            active = false;
        }
        State(Matrix4fc logicalToRender) {
            inverse = new Matrix4f(logicalToRender).invert();
            active = true;
        }
    }

    public static Scope begin(Matrix4fc logicalToRender) {
        State previous = CURRENT.get();
        CURRENT.set(new State(logicalToRender));
        return new Scope(previous);
    }

    // PiP space starts at (0,0) in GUI units. GPU scissor coordinates use the target's
    // physical pixels with a bottom-left origin. The outer window may have a different size.
    static Scope beginTarget(Matrix4fc logicalToRender, int width, int height) {
        Scope scope = begin(logicalToRender);
        State state = CURRENT.get();
        state.previousScissor = new ScissorState(RenderSystem.getScissorStateForRenderTypeDraws());
        state.viewWidth = width;
        state.viewHeight = height;
        state.scaleX = logicalToRender.m00();
        state.scaleY = logicalToRender.m11();
        RenderSystem.disableScissorForRenderTypeDraws();
        return scope;
    }

    static void applyScissor() {
        State state = CURRENT.get();
        if (state.previousScissor == null) return;
        if (state.shapes.isEmpty()) {
            RenderSystem.disableScissorForRenderTypeDraws();
            return;
        }
        ScissorState clip = scissor(state.shapes, state.scaleX, state.scaleY, state.viewWidth, state.viewHeight);
        RenderSystem.getScissorStateForRenderTypeDraws().setFrom(clip);
    }

    static ScissorState scissor(Iterable<Shape> shapes, float scaleX, float scaleY, int width, int height) {
        int x0 = 0, y0 = 0, x1 = width, y1 = height;
        for (Shape shape : shapes) {
            x0 = Math.max(x0, Math.round(shape.x * scaleX));
            y0 = Math.max(y0, Math.round(shape.y * scaleY));
            x1 = Math.min(x1, Math.round((shape.x + shape.width) * scaleX));
            y1 = Math.min(y1, Math.round((shape.y + shape.height) * scaleY));
        }
        var clip = new ScissorState();
        clip.enable(Math.min(x0, width), height - Math.max(y1, 0), Math.max(0, x1 - x0), Math.max(0, y1 - y0));
        return clip;
    }

    public static final class Scope implements AutoCloseable {
        private final State previous;
        private Scope(State previous) {
            this.previous = previous;
        }
        @Override
        public void close() {
            var scissor = CURRENT.get().previousScissor;
            if (scissor != null) RenderSystem.getScissorStateForRenderTypeDraws().setFrom(scissor);
            CURRENT.set(previous);
        }
    }

    public static OrderedSubmitNodeCollector ordered(SubmitNodeCollector collector) {
        State state = CURRENT.get();
        return state.active ? collector.order(state.drawOrder++) : collector;
    }

    static void resetOrder() {
        CURRENT.get().drawOrder = 0;
    }

    public static void submit(
            SubmitNodeCollector collector, PoseStack poseStack, RenderType type, SubmitNodeCollector.CustomGeometryRenderer draw) {
        var state = CURRENT.get();
        // RenderType.prepare() captures the active hardware scissor. Only rounded edges
        // require interpolating GUI attributes before submitting the resulting primitives.
        var target = type;
        var renderer = draw;
        if (!state.shapes.isEmpty() && (state.previousScissor == null || state.shapes.stream().anyMatch(shape -> shape.rounded))) {
            var clip = snapshot();
            target = NativeGuiRenderTypes.independent(type);
            renderer = (pose, output) -> {
                var clipped = clip.wrap(output, type.primitiveTopology());
                draw.render(pose, clipped);
                clipped.finish();
            };
        }
        var order = ordered(collector);
        if (state.previousScissor != null && draw instanceof Geometry && !target.isOutline()) {
            // GUI batches may mix opaque and blended pipelines. Use a single native phase so
            // later opaque widgets cannot jump ahead of earlier blended widgets.
            order.submitSpecial(RenderPhaseKeys.TRANSLUCENT_CUSTOM_GEOMETRY,
                    new CustomFeatureRenderer.Submit(poseStack.last().copy(), target, renderer));
        } else {
            order.submitCustomGeometry(poseStack, target, renderer);
        }
    }

    public static void push(float x, float y, float width, float height, float radius) {
        CURRENT.get().shapes.addLast(new Shape(x, y, Math.max(0, width), Math.max(0, height), radius));
    }

    public static void pop() {
        State state = CURRENT.get();
        if (!state.shapes.isEmpty()) state.shapes.removeLast();
    }

    public static Snapshot snapshot() {
        State state = CURRENT.get();
        return new Snapshot(List.copyOf(state.shapes), new Matrix4f(state.inverse));
    }

    public record Point(float x, float y) {}

    public static final class Shape {
        final float x, y, width, height;
        final boolean rounded;
        final List<Point> polygon;
        Shape(float x, float y, float width, float height, float radius) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            float r = Math.max(0, Math.min(radius, Math.min(width, height) * 0.5f));
            this.rounded = r > 0;
            ArrayList<Point> points = new ArrayList<>();
            if (r == 0) {
                points.add(new Point(x, y));
                points.add(new Point(x + width, y));
                points.add(new Point(x + width, y + height));
                points.add(new Point(x, y + height));
            } else {
                // Bound each chord's error below 0.05 GUI pixels, including scaled/PiP windows.
                int steps = Math.max(4, (int) Math.ceil(Math.PI / 2 / Math.acos(Math.max(-1, 1 - 0.05 / r))));
                arc(points, x + width - r, y + r, r, -Math.PI / 2, steps);
                arc(points, x + width - r, y + height - r, r, 0, steps);
                arc(points, x + r, y + height - r, r, Math.PI / 2, steps);
                arc(points, x + r, y + r, r, Math.PI, steps);
            }
            polygon = List.copyOf(points);
        }
        private static void arc(List<Point> points, float x, float y, float r, double start, int steps) {
            for (int i = 0; i <= steps; i++) {
                double a = start + Math.PI / 2 * i / steps;
                points.add(new Point(x + r * (float) Math.cos(a), y + r * (float) Math.sin(a)));
            }
        }
    }

    public record Snapshot(List<Shape> shapes, Matrix4f inverse) {
        public ClippedConsumer wrap(VertexConsumer output, PrimitiveTopology topology) {
            return new ClippedConsumer(output, topology, this);
        }
    }

    private static final int COLOR = 1;
    private static final int UV = 2;
    private static final int OVERLAY = 4;
    private static final int LIGHT = 8;
    private static final int NORMAL = 16;
    private static final int LINE_WIDTH = 32;

    private static final class Vertex {
        float x, y, z, lx, ly, u, v, nx, ny, nz, lineWidth = 1;
        int red = 255, green = 255, blue = 255, alpha = 255, overlayX, overlayY, lightX, lightY;
        int attributes;
        Vertex interpolate(Vertex b, float t) {
            Vertex c = new Vertex();
            c.x = mix(x, b.x, t);
            c.y = mix(y, b.y, t);
            c.z = mix(z, b.z, t);
            c.lx = mix(lx, b.lx, t);
            c.ly = mix(ly, b.ly, t);
            c.u = mix(u, b.u, t);
            c.v = mix(v, b.v, t);
            c.red = mix(red, b.red, t);
            c.green = mix(green, b.green, t);
            c.blue = mix(blue, b.blue, t);
            c.alpha = mix(alpha, b.alpha, t);
            c.nx = mix(nx, b.nx, t);
            c.ny = mix(ny, b.ny, t);
            c.nz = mix(nz, b.nz, t);
            c.overlayX = mix(overlayX, b.overlayX, t);
            c.overlayY = mix(overlayY, b.overlayY, t);
            c.lightX = mix(lightX, b.lightX, t);
            c.lightY = mix(lightY, b.lightY, t);
            c.lineWidth = mix(lineWidth, b.lineWidth, t);
            c.attributes = attributes | b.attributes;
            return c;
        }
        private static float mix(float a, float b, float t) {
            return a + (b - a) * t;
        }
        private static int mix(int a, int b, float t) {
            return Math.round(a + (b - a) * t);
        }
        void emit(VertexConsumer target) {
            target.addVertex(x, y, z);
            if ((attributes & COLOR) != 0) target.setColor(red, green, blue, alpha);
            if ((attributes & UV) != 0) target.setUv(u, v);
            if ((attributes & OVERLAY) != 0) target.setUv1(overlayX, overlayY);
            if ((attributes & LIGHT) != 0) target.setUv2(lightX, lightY);
            if ((attributes & NORMAL) != 0) target.setNormal(nx, ny, nz);
            if ((attributes & LINE_WIDTH) != 0) target.setLineWidth(lineWidth);
        }
    }

    private abstract static class Attributes implements VertexConsumer {
        protected Vertex current;

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            current.red = r;
            current.green = g;
            current.blue = b;
            current.alpha = a;
            current.attributes |= COLOR;
            return this;
        }
        @Override
        public VertexConsumer setColor(int argb) {
            return setColor((argb >>> 16) & 255, (argb >>> 8) & 255, argb & 255, (argb >>> 24) & 255);
        }
        @Override
        public VertexConsumer setUv(float u, float v) {
            current.u = u;
            current.v = v;
            current.attributes |= UV;
            return this;
        }
        @Override
        public VertexConsumer setUv1(int x, int y) {
            current.overlayX = x;
            current.overlayY = y;
            current.attributes |= OVERLAY;
            return this;
        }
        @Override
        public VertexConsumer setUv2(int x, int y) {
            current.lightX = x;
            current.lightY = y;
            current.attributes |= LIGHT;
            return this;
        }
        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            current.nx = x;
            current.ny = y;
            current.nz = z;
            current.attributes |= NORMAL;
            return this;
        }
        @Override
        public VertexConsumer setLineWidth(float width) {
            current.lineWidth = width;
            current.attributes |= LINE_WIDTH;
            return this;
        }
    }

    /** Records only dynamic GUI vertices. Skin geometry uses its own persistent GPU buffers. */
    public static final class Geometry extends Attributes implements SubmitNodeCollector.CustomGeometryRenderer {
        private final ArrayList<Vertex> vertices = new ArrayList<>();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            current = new Vertex();
            current.x = x;
            current.y = y;
            current.z = z;
            vertices.add(current);
            return this;
        }

        @Override
        public void render(PoseStack.Pose pose, VertexConsumer output) {
            for (var vertex : vertices) vertex.emit(output);
        }

        public boolean isEmpty() {
            return vertices.isEmpty();
        }
    }

    /** Clips complete primitives before emitting any vertices into the native renderer. */
    public static final class ClippedConsumer extends Attributes {
        private final VertexConsumer output;
        private final PrimitiveTopology topology;
        private final Snapshot snapshot;
        private final ArrayList<Vertex> primitive = new ArrayList<>(4);
        private final Vector3f logical = new Vector3f();
        private final ArrayList<Vertex> polygon = new ArrayList<>();
        private final ArrayList<Vertex> scratch = new ArrayList<>();
        private Vertex stripPrevious, stripFirst;
        private int stripCount;

        ClippedConsumer(VertexConsumer output, PrimitiveTopology topology, Snapshot snapshot) {
            this.output = output;
            this.topology = topology;
            this.snapshot = snapshot;
        }
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            commit();
            current = new Vertex();
            current.x = x;
            current.y = y;
            current.z = z;
            snapshot.inverse.transformPosition(logical.set(x, y, z));
            current.lx = logical.x;
            current.ly = logical.y;
            return this;
        }
        public void finish() {
            commit();
            primitive.clear();
        }
        private void commit() {
            if (current == null) return;
            Vertex vertex = current;
            current = null;
            if (topology == PrimitiveTopology.POINTS) {
                if (inside(vertex)) vertex.emit(output);
                return;
            }
            if (topology == PrimitiveTopology.DEBUG_LINE_STRIP) {
                // Emit independent segments so gaps at a clip boundary remain disconnected.
                if (stripPrevious != null) emitLine(stripPrevious, vertex);
                stripPrevious = vertex;
                return;
            }
            primitive.add(vertex);
            // BufferBuilder duplicates each LINES endpoint after clipping.
            int group = switch (topology) {
                case QUADS -> 4;
                case DEBUG_LINES, LINES -> 2;
                default -> 3;
            };
            if (topology == PrimitiveTopology.TRIANGLE_STRIP || topology == PrimitiveTopology.TRIANGLE_FAN) {
                stripCount++;
                if (stripCount < 3) return;
                if (stripFirst == null) stripFirst = primitive.get(0);
                int n = primitive.size();
                Vertex a = topology == PrimitiveTopology.TRIANGLE_FAN ? stripFirst : primitive.get(n - 3);
                Vertex b = primitive.get(n - 2), c = primitive.get(n - 1);
                if (topology == PrimitiveTopology.TRIANGLE_STRIP && (stripCount & 1) == 0)
                    triangle(b, a, c);
                else
                    triangle(a, b, c);
                if (primitive.size() > 3) primitive.remove(0);
                return;
            }
            if (primitive.size() == group) {
                if (group == 2)
                    emitLine(primitive.get(0), primitive.get(1));
                else {
                    triangle(primitive.get(0), primitive.get(1), primitive.get(2));
                    if (group == 4) triangle(primitive.get(2), primitive.get(3), primitive.get(0));
                }
                primitive.clear();
            }
        }
        private boolean inside(Vertex v) {
            for (Shape s : snapshot.shapes) {
                if (s.width <= 0 || s.height <= 0) return false;
                for (int i = 0; i < s.polygon.size(); i++)
                    if (distance(s.polygon.get(i), s.polygon.get((i + 1) % s.polygon.size()), v) < -1e-5f) return false;
            }
            return true;
        }
        private void triangle(Vertex a, Vertex b, Vertex c) {
            // Sutherland-Hodgman clipping against the convex mask. Reuse both lists for
            // each triangle, including text glyphs within rounded scrolling containers.
            var vertices = polygon;
            var clipped = scratch;
            vertices.clear();
            vertices.add(a);
            vertices.add(b);
            vertices.add(c);
            for (Shape shape : snapshot.shapes) {
                if (shape.width <= 0 || shape.height <= 0) return;
                for (int i = 0; i < shape.polygon.size() && !vertices.isEmpty(); i++) {
                    Point p = shape.polygon.get(i), q = shape.polygon.get((i + 1) % shape.polygon.size());
                    clipped.clear();
                    Vertex prev = vertices.get(vertices.size() - 1);
                    float dPrev = distance(p, q, prev);
                    for (Vertex next : vertices) {
                        float dNext = distance(p, q, next);
                        boolean prevIn = dPrev >= -1e-5f, nextIn = dNext >= -1e-5f;
                        if (prevIn != nextIn) clipped.add(prev.interpolate(next, Math.max(0, Math.min(1, dPrev / (dPrev - dNext)))));
                        if (nextIn) clipped.add(next);
                        prev = next;
                        dPrev = dNext;
                    }
                    var previous = vertices;
                    vertices = clipped;
                    clipped = previous;
                }
            }
            for (int i = 1; i + 1 < vertices.size(); i++) emitTriangle(vertices.get(0), vertices.get(i), vertices.get(i + 1));
        }
        private void emitTriangle(Vertex a, Vertex b, Vertex c) {
            a.emit(output);
            b.emit(output);
            c.emit(output);
            if (topology == PrimitiveTopology.QUADS) c.emit(output); // second indexed triangle is degenerate
        }
        private void emitLine(Vertex a, Vertex b) {
            Vertex[] clipped = clipLine(a, b);
            if (clipped != null) {
                clipped[0].emit(output);
                clipped[1].emit(output);
            }
        }
        private Vertex[] clipLine(Vertex a, Vertex b) {
            float from = 0, to = 1;
            for (Shape s : snapshot.shapes) {
                if (s.width <= 0 || s.height <= 0) return null;
                for (int i = 0; i < s.polygon.size(); i++) {
                    Point p = s.polygon.get(i), q = s.polygon.get((i + 1) % s.polygon.size());
                    float da = distance(p, q, a), db = distance(p, q, b);
                    if (da < 0 && db < 0) return null;
                    if (da < 0) from = Math.max(from, da / (da - db));
                    if (db < 0) to = Math.min(to, da / (da - db));
                }
            }
            if (from > to) return null;
            return new Vertex[] {from == 0 ? a : a.interpolate(b, from), to == 1 ? b : a.interpolate(b, to)};
        }
        private static float distance(Point a, Point b, Vertex p) {
            return (b.x - a.x) * (p.ly - a.y) - (b.y - a.y) * (p.lx - a.x);
        }
    }
}
