package moe.plushie.armourers_workshop.compat.client.renderer.vertex;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.vertex.VertexFormat;
import moe.plushie.armourers_workshop.api.client.IVertexFormat;

public abstract class AbstractVertexFormatImpl implements IVertexFormat {

    public static AbstractVertexFormat create(VertexFormat format, PrimitiveTopology topology) {
        var mode = switch (topology) {
            case LINES -> Mode.LINES;
            case DEBUG_LINES -> Mode.DEBUG_LINES;
            case DEBUG_LINE_STRIP -> Mode.DEBUG_LINE_STRIP;
            case TRIANGLES -> Mode.TRIANGLES;
            case TRIANGLE_STRIP -> Mode.TRIANGLE_STRIP;
            case TRIANGLE_FAN -> Mode.TRIANGLE_FAN;
            case QUADS -> Mode.QUADS;
            case POINTS -> throw new IllegalArgumentException("Armourer's Workshop does not support point primitives");
        };
        return new AbstractVertexFormat(format, mode);
    }
}
