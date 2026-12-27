package moe.plushie.armourers_workshop.test;

import moe.plushie.armourers_workshop.core.math.OpenRectangle3f;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimation;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimationData;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryType;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryTypes;
import moe.plushie.armourers_workshop.core.skin.geometry.collection.SkinGeometrySetV1;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperties;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperty;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintColor;
import moe.plushie.armourers_workshop.core.utils.OpenDirection;
import moe.plushie.armourers_workshop.core.utils.OpenPrimitive;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

public final class AnimatedHat {
    public static final String NAME = "Sunrail Hat";
    private static final String BONE = "Sun";

    public static Skin create() {
        var sun = new SkinPart.Builder(SkinPartTypes.ADVANCED)
                .name(BONE)
                .geometries(layers(SkinGeometryTypes.BLOCK_GLOWING, 4, 4, -14,
                        0xffffef20, 0xffffef20, 0xffffef20, 0xffffef20))
                .build();
        var brim = new SkinPart.Builder(SkinPartTypes.BIPPED_HEAD)
                .name("Brim")
                .geometries(layers(SkinGeometryTypes.BLOCK_SOLID, 14, 10, -10, 0xff133055, 0xff22cbd5))
                .children(List.of(sun))
                .build();
        var properties = new SkinProperties();
        properties.put(SkinProperty.ALL_CUSTOM_NAME, NAME);
        var hat = new Skin.Builder(SkinTypes.ARMOR_HEAD)
                .version(SkinSerializer.Versions.LATEST)
                .properties(properties)
                .parts(List.of(brim))
                .animations(List.of(idle(BONE, 5, 0, 0)))
                .build();
        var decoded = roundTrip(hat);
        var decodedSun = decoded.parts().getFirst().children().getFirst();
        if (!BONE.equals(decodedSun.name()) || decodedSun.geometries().size() != sun.geometries().size()) {
            throw new AssertionError("Animated hat lost its moving block during serialization");
        }
        return decoded;
    }

    static SkinAnimationData idle(String bone, float x, float y, float z) {
        return new SkinAnimationData("idle", 2, SkinAnimationData.Loop.LOOP, List.of(motion(bone, x, y, z)));
    }

    static SkinAnimationData.Animator motion(String bone, float x, float y, float z) {
        return new SkinAnimationData.Animator(bone, 0,
                List.of(position(0, -x, -y, -z), position(1, x, y, z), position(2, -x, -y, -z)));
    }

    private static SkinAnimationData.Keyframe position(float time, float x, float y, float z) {
        var point = new SkinAnimationData.Point.Bone(OpenPrimitive.of(x), OpenPrimitive.of(y), OpenPrimitive.of(z));
        return new SkinAnimationData.Keyframe(time, SkinAnimation.Channel.TRANSLATION.key(),
                SkinAnimationData.Interpolation.linear(), List.of(point));
    }

    // Head-local coordinates, with the top of the player's head at y = -8.
    private static SkinGeometrySetV1 layers(SkinGeometryType type, int width, int depth, int y, int... colors) {
        var cubes = new SkinGeometrySetV1(width * depth * colors.length);
        int index = 0;
        for (int color : colors) {
            var paint = SkinPaintColor.of(color);
            for (int x = 0; x < width; x++) {
                for (int z = 0; z < depth; z++) {
                    var cube = cubes.get(index++);
                    cube.setType(type);
                    cube.setBoundingBox(new OpenRectangle3f(x - width / 2, y, z - depth / 2, 1, 1, 1));
                    for (var side : OpenDirection.values()) cube.setPaintColor(side, paint);
                }
            }
            y++;
        }
        return cubes;
    }

    static Skin roundTrip(Skin skin) {
        try {
            var bytes = new ByteArrayOutputStream();
            SkinSerializer.writeToStream(skin, null, bytes);
            var decoded = SkinSerializer.readFromStream(null, new ByteArrayInputStream(bytes.toByteArray()));
            var idle = decoded.animations().getFirst();
            var motion = idle.animators().getFirst();
            var expected = skin.animations().getFirst().animators().getFirst();
            if (!skin.customName().equals(decoded.customName()) || decoded.type() != skin.type()
                    || !"idle".equals(idle.name()) || idle.loop() != SkinAnimationData.Loop.LOOP || idle.duration() != 2
                    || !expected.bone().equals(motion.bone()) || motion.keyframes().size() != 3) {
                throw new AssertionError("Lost skin metadata or idle animation for " + skin.customName());
            }
            for (int i = 0; i < motion.keyframes().size(); i++) {
                var frame = motion.keyframes().get(i);
                var point = (SkinAnimationData.Point.Bone) frame.points().getFirst();
                var source = (SkinAnimationData.Point.Bone) expected.keyframes().get(i).points().getFirst();
                if (frame.time() != i || !SkinAnimation.Channel.TRANSLATION.key().equals(frame.channel())
                        || point.x().floatValue() != source.x().floatValue() || point.y().floatValue() != source.y().floatValue()
                        || point.z().floatValue() != source.z().floatValue()) {
                    throw new AssertionError("Incorrect position keyframe " + i + " for " + skin.customName());
                }
            }
            return decoded;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to serialize " + skin.customName(), e);
        }
    }
}
