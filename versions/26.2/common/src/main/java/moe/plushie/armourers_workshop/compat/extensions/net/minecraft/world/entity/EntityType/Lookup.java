package moe.plushie.armourers_workshop.compat.extensions.net.minecraft.world.entity.EntityType;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;

import java.util.Optional;

import manifold.ext.rt.api.Extension;
import manifold.ext.rt.api.ThisClass;

@Extension
public class Lookup {

    public static Optional<EntityType<?>> byString(@ThisClass Class<?> type, String id) {
        return BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse(id));
    }
}
