package adris.altoclef.eventbus.events;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

// a block our own local player actually placed (including non-solid ones the built-in placement hook does not carry)
public class OwnBlockPlacedEvent {
    public final BlockPos blockPos;
    public final BlockState blockState;

    public OwnBlockPlacedEvent(BlockPos blockPos, BlockState blockState) {
        this.blockPos = blockPos;
        this.blockState = blockState;
    }
}
