package moe.plushie.armourers_workshop.api.registry;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

//#if MC >= 260200
//# import java.util.function.Predicate;
//#endif
import java.util.function.ToIntFunction;

@SuppressWarnings("unused")
public interface IBlockBuilder<T extends Block> extends IRegistryBuilder<T> {

    IBlockBuilder<T> noCollission();

    IBlockBuilder<T> noOcclusion();

    IBlockBuilder<T> noLootTable();

    IBlockBuilder<T> friction(float f);

    IBlockBuilder<T> speedFactor(float f);

    IBlockBuilder<T> jumpFactor(float f);

    IBlockBuilder<T> sound(SoundType soundType);

    IBlockBuilder<T> lightLevel(ToIntFunction<BlockState> toIntFunction);

    IBlockBuilder<T> strength(float f, float g);

    IBlockBuilder<T> randomTicks();

    IBlockBuilder<T> dynamicShape();

    IBlockBuilder<T> air();

    IBlockBuilder<T> forceSolid();

    IBlockBuilder<T> isValidSpawn(BlockBehaviour.StateArgumentPredicate<EntityType<?>> stateArgumentPredicate);

    IBlockBuilder<T> isRedstoneConductor(BlockBehaviour.StatePredicate statePredicate);

    IBlockBuilder<T> isSuffocating(BlockBehaviour.StatePredicate statePredicate);

    IBlockBuilder<T> isViewBlocking(BlockBehaviour.StatePredicate statePredicate);

    //#if MC >= 260200
    //# IBlockBuilder<T> emissiveRendering(Predicate<BlockState> statePredicate);
    //#else
    IBlockBuilder<T> emissiveRendering(BlockBehaviour.StatePredicate statePredicate);
    //#endif

    IBlockBuilder<T> requiresCorrectToolForDrops();

    default IBlockBuilder<T> lightLevel(int level) {
        return lightLevel(state -> level);
    }
}
