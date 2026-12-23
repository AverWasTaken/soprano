/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.pathing.movement;

import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.movements.*;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.Direction;

/**
 * An enum of all possible movements attached to all possible directions they could be taken in
 *
 * @author leijurv
 */
public enum Moves {
    DOWNWARD(0, -1, 0) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementDownward(context.getBaritone(), src, src.below());
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementDownward.cost(context, x, y, z);
        }
    },

    PILLAR(0, +1, 0) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementPillar(context.getBaritone(), src, src.above());
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementPillar.cost(context, x, y, z);
        }
    },

    TRAVERSE_NORTH(0, 0, -1) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementTraverse(context.getBaritone(), src, src.north());
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementTraverse.cost(context, x, y, z, x, z - 1);
        }
    },

    TRAVERSE_SOUTH(0, 0, +1) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementTraverse(context.getBaritone(), src, src.south());
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementTraverse.cost(context, x, y, z, x, z + 1);
        }
    },

    TRAVERSE_EAST(+1, 0, 0) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementTraverse(context.getBaritone(), src, src.east());
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementTraverse.cost(context, x, y, z, x + 1, z);
        }
    },

    TRAVERSE_WEST(-1, 0, 0) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementTraverse(context.getBaritone(), src, src.west());
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementTraverse.cost(context, x, y, z, x - 1, z);
        }
    },

    ASCEND_NORTH(0, +1, -1) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementAscend(context.getBaritone(), src, new BetterBlockPos(src.x, src.y + 1, src.z - 1));
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementAscend.cost(context, x, y, z, x, z - 1);
        }
    },

    ASCEND_SOUTH(0, +1, +1) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementAscend(context.getBaritone(), src, new BetterBlockPos(src.x, src.y + 1, src.z + 1));
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementAscend.cost(context, x, y, z, x, z + 1);
        }
    },

    ASCEND_EAST(+1, +1, 0) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementAscend(context.getBaritone(), src, new BetterBlockPos(src.x + 1, src.y + 1, src.z));
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementAscend.cost(context, x, y, z, x + 1, z);
        }
    },

    ASCEND_WEST(-1, +1, 0) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return new MovementAscend(context.getBaritone(), src, new BetterBlockPos(src.x - 1, src.y + 1, src.z));
        }

        @Override
        public double cost(CalculationContext context, int x, int y, int z) {
            return MovementAscend.cost(context, x, y, z, x - 1, z);
        }
    },

    DESCEND_EAST(+1, -1, 0, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            if (res.y == src.y - 1) {
                return new MovementDescend(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            } else {
                return new MovementFall(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            }
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDescend.cost(context, x, y, z, x + 1, z, result);
        }
    },

    DESCEND_WEST(-1, -1, 0, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            if (res.y == src.y - 1) {
                return new MovementDescend(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            } else {
                return new MovementFall(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            }
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDescend.cost(context, x, y, z, x - 1, z, result);
        }
    },

    DESCEND_NORTH(0, -1, -1, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            if (res.y == src.y - 1) {
                return new MovementDescend(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            } else {
                return new MovementFall(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            }
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDescend.cost(context, x, y, z, x, z - 1, result);
        }
    },

    DESCEND_SOUTH(0, -1, +1, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            if (res.y == src.y - 1) {
                return new MovementDescend(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            } else {
                return new MovementFall(context.getBaritone(), src, new BetterBlockPos(res.x, res.y, res.z));
            }
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDescend.cost(context, x, y, z, x, z + 1, result);
        }
    },

    DIAGONAL_NORTHEAST(+1, 0, -1, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            return new MovementDiagonal(context.getBaritone(), src, Direction.NORTH, Direction.EAST, res.y - src.y);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDiagonal.cost(context, x, y, z, x + 1, z - 1, result);
        }
    },

    DIAGONAL_NORTHWEST(-1, 0, -1, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            return new MovementDiagonal(context.getBaritone(), src, Direction.NORTH, Direction.WEST, res.y - src.y);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDiagonal.cost(context, x, y, z, x - 1, z - 1, result);
        }
    },

    DIAGONAL_SOUTHEAST(+1, 0, +1, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            return new MovementDiagonal(context.getBaritone(), src, Direction.SOUTH, Direction.EAST, res.y - src.y);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDiagonal.cost(context, x, y, z, x + 1, z + 1, result);
        }
    },

    DIAGONAL_SOUTHWEST(-1, 0, +1, false, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            MutableMoveResult res = new MutableMoveResult();
            apply(context, src.x, src.y, src.z, res);
            return new MovementDiagonal(context.getBaritone(), src, Direction.SOUTH, Direction.WEST, res.y - src.y);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementDiagonal.cost(context, x, y, z, x - 1, z + 1, result);
        }
    },

    PARKOUR_NORTH(0, 0, -4, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementParkour.cost(context, src, Direction.NORTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementParkour.cost(context, x, y, z, Direction.NORTH, result);
        }
    },

    PARKOUR_SOUTH(0, 0, +4, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementParkour.cost(context, src, Direction.SOUTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementParkour.cost(context, x, y, z, Direction.SOUTH, result);
        }
    },

    PARKOUR_EAST(+4, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementParkour.cost(context, src, Direction.EAST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementParkour.cost(context, x, y, z, Direction.EAST, result);
        }
    },

    PARKOUR_WEST(-4, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementParkour.cost(context, src, Direction.WEST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementParkour.cost(context, x, y, z, Direction.WEST, result);
        }
    },

    // 4 is NeoJump.MAX_DIST, which is package private over in movements. neos are always flat, hence dynamicY false
    NEO_NORTH(0, 0, -4, true, false) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementNeo.cost(context, src, Direction.NORTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementNeo.cost(context, x, y, z, Direction.NORTH, result);
        }
    },

    NEO_SOUTH(0, 0, +4, true, false) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementNeo.cost(context, src, Direction.SOUTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementNeo.cost(context, x, y, z, Direction.SOUTH, result);
        }
    },

    NEO_EAST(+4, 0, 0, true, false) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementNeo.cost(context, src, Direction.EAST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementNeo.cost(context, x, y, z, Direction.EAST, result);
        }
    },

    NEO_WEST(-4, 0, 0, true, false) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementNeo.cost(context, src, Direction.WEST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementNeo.cost(context, x, y, z, Direction.WEST, result);
        }
    },

    // 7 is MomentumJump.MAX_DIST, which is package private over in movements. dy is wherever the landing is, so y is dynamic too.
    // the PAD ones land on a block in the middle, jump again, and end at the far landing: one dest per move, so they need their own
    MOMENTUM_NORTH(0, 0, -7, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.NORTH, false);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.NORTH, false, result);
        }
    },

    MOMENTUM_SOUTH(0, 0, +7, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.SOUTH, false);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.SOUTH, false, result);
        }
    },

    MOMENTUM_EAST(+7, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.EAST, false);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.EAST, false, result);
        }
    },

    MOMENTUM_WEST(-7, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.WEST, false);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.WEST, false, result);
        }
    },

    MOMENTUM_PAD_NORTH(0, 0, -7, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.NORTH, true);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.NORTH, true, result);
        }
    },

    MOMENTUM_PAD_SOUTH(0, 0, +7, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.SOUTH, true);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.SOUTH, true, result);
        }
    },

    MOMENTUM_PAD_EAST(+7, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.EAST, true);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.EAST, true, result);
        }
    },

    MOMENTUM_PAD_WEST(-7, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementMomentum.cost(context, src, Direction.WEST, true);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementMomentum.cost(context, x, y, z, Direction.WEST, true, result);
        }
    },

    // 4 is ClimbJump.MAX_DIST, which is package private over in movements. the landing is wherever the sim says it is, so both
    // x z and y are dynamic
    CLIMB_GRAB_NORTH(0, 0, -4, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.grab(context, src, Direction.NORTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.grab(context, x, y, z, Direction.NORTH, result);
        }
    },

    CLIMB_GRAB_SOUTH(0, 0, +4, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.grab(context, src, Direction.SOUTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.grab(context, x, y, z, Direction.SOUTH, result);
        }
    },

    CLIMB_GRAB_EAST(+4, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.grab(context, src, Direction.EAST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.grab(context, x, y, z, Direction.EAST, result);
        }
    },

    CLIMB_GRAB_WEST(-4, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.grab(context, src, Direction.WEST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.grab(context, x, y, z, Direction.WEST, result);
        }
    },

    CLIMB_LEAP_NORTH(0, 0, -4, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.leap(context, src, Direction.NORTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.leap(context, x, y, z, Direction.NORTH, result);
        }
    },

    CLIMB_LEAP_SOUTH(0, 0, +4, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.leap(context, src, Direction.SOUTH);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.leap(context, x, y, z, Direction.SOUTH, result);
        }
    },

    CLIMB_LEAP_EAST(+4, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.leap(context, src, Direction.EAST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.leap(context, x, y, z, Direction.EAST, result);
        }
    },

    CLIMB_LEAP_WEST(-4, 0, 0, true, true) {
        @Override
        public Movement apply0(CalculationContext context, BetterBlockPos src) {
            return MovementClimb.leap(context, src, Direction.WEST);
        }

        @Override
        public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
            MovementClimb.leap(context, x, y, z, Direction.WEST, result);
        }
    },

    // Additional dry parkour edges. The short constructor marks a Cadence
    // direction. Axial directions scan for a post. Diagonal directions
    // check the near landing first, then the longer gap in the same lane.
    CADENCE_E1(1,0), CADENCE_W1(-1,0), CADENCE_S1(0,1), CADENCE_N1(0,-1),
    CADENCE_E1S2(1,2), CADENCE_E1N2(1,-2), CADENCE_W1S2(-1,2), CADENCE_W1N2(-1,-2),
    CADENCE_E2S1(2,1), CADENCE_E2N1(2,-1), CADENCE_W2S1(-2,1), CADENCE_W2N1(-2,-1),
    CADENCE_E2S2(2,2), CADENCE_E2N2(2,-2), CADENCE_W2S2(-2,2), CADENCE_W2N2(-2,-2),
    CADENCE_E1S3(1,3), CADENCE_E1N3(1,-3), CADENCE_W1S3(-1,3), CADENCE_W1N3(-1,-3),
    CADENCE_E3S1(3,1), CADENCE_E3N1(3,-1), CADENCE_W3S1(-3,1), CADENCE_W3N1(-3,-1),
    CADENCE_E2S3(2,3), CADENCE_E2N3(2,-3), CADENCE_W2S3(-2,3), CADENCE_W2N3(-2,-3),
    CADENCE_E3S2(3,2), CADENCE_E3N2(3,-2), CADENCE_W3S2(-3,2), CADENCE_W3N2(-3,-2),

    FORD_EAST(1,0,true), FORD_WEST(-1,0,true), FORD_SOUTH(0,1,true), FORD_NORTH(0,-1,true),

    STEP_EAST(1,0,Interaction.STEP), STEP_WEST(-1,0,Interaction.STEP),
    STEP_SOUTH(0,1,Interaction.STEP), STEP_NORTH(0,-1,Interaction.STEP),
    WALL_EAST(1,0,Interaction.WALL), WALL_WEST(-1,0,Interaction.WALL),
    WALL_SOUTH(0,1,Interaction.WALL), WALL_NORTH(0,-1,Interaction.WALL),
    WATERFALL_EAST(1,0,Interaction.WATERFALL), WATERFALL_WEST(-1,0,Interaction.WATERFALL),
    WATERFALL_SOUTH(0,1,Interaction.WATERFALL), WATERFALL_NORTH(0,-1,Interaction.WATERFALL),
    CLIFF_EAST(1,0,Interaction.CLIFF), CLIFF_WEST(-1,0,Interaction.CLIFF),
    CLIFF_SOUTH(0,1,Interaction.CLIFF), CLIFF_NORTH(0,-1,Interaction.CLIFF),
    RUNOFF_EAST(1,0,Interaction.RUNOFF), RUNOFF_WEST(-1,0,Interaction.RUNOFF),
    RUNOFF_SOUTH(0,1,Interaction.RUNOFF), RUNOFF_NORTH(0,-1,Interaction.RUNOFF);

    private enum Interaction { STEP, WALL, WATERFALL, RUNOFF, CLIFF }
    private final Interaction interaction;

    public final boolean cadence;
    public final boolean ford;
    public final boolean dynamicXZ;
    public final boolean dynamicY;

    public final int xOffset;
    public final int yOffset;
    public final int zOffset;

    Moves(int x, int y, int z, boolean dynamicXZ, boolean dynamicY) {
        this(x,y,z,dynamicXZ,dynamicY,false,false);
    }

    Moves(int dx, int dz) {
        this(dx,0,dz,true,true,true,false);
    }

    Moves(int dx,int dz,boolean ford) {
        this(dx,0,dz,true,true,false,ford);
    }

    Moves(int x, int y, int z, boolean dynamicXZ, boolean dynamicY, boolean cadence, boolean ford) {
        this(x,y,z,dynamicXZ,dynamicY,cadence,ford,null);
    }

    Moves(int dx, int dz, Interaction interaction) {
        this(dx,0,dz,true,true,false,false,interaction);
    }

    Moves(int x, int y, int z, boolean dynamicXZ, boolean dynamicY, boolean cadence, boolean ford, Interaction interaction) {
        this.interaction = interaction;
        this.cadence = cadence;
        this.ford = ford;
        this.xOffset = x;
        this.yOffset = y;
        this.zOffset = z;
        this.dynamicXZ = dynamicXZ;
        this.dynamicY = dynamicY;
    }

    Moves(int x, int y, int z) {
        this(x, y, z, false, false);
    }

    public Movement apply0(CalculationContext context, BetterBlockPos src) {
        if (!cadence && !ford && interaction == null) throw new UnsupportedOperationException(name());
        MutableMoveResult result = new MutableMoveResult();
        boolean stack = false;
        if (interaction == Interaction.WALL) stack = wall(context,src.x,src.y,src.z,result);
        else apply(context,src.x,src.y,src.z,result);
        BetterBlockPos dest = result.cost>=Movement.COST_INF ? src : new BetterBlockPos(result.x,result.y,result.z);
        if (interaction == Interaction.STEP) return Math.abs(dest.x-src.x)+Math.abs(dest.z-src.z)>4
                ? new MovementCadenceStair(context,src,dest) : new MovementCadenceStep(context,src,dest);
        if (stack) return new MovementCadenceStack(context,src,dest);
        if (interaction == Interaction.WALL) return new MovementCadenceWater(context,src,dest);
        if (interaction == Interaction.WATERFALL) return new MovementWaterfall(context,src,dest);
        if (interaction == Interaction.CLIFF) return new MovementCliffJump(context,src,dest);
        if (interaction == Interaction.RUNOFF) return new MovementCurrentHop(context,src,dest);
        return ford ? new MovementCadenceWade(context,src,dest) : new MovementCadenceJump(context,src,dest);
    }

    private boolean wall(CalculationContext context,int x,int y,int z,MutableMoveResult result) {
        MovementCadenceWater.price(context,x,y,z,xOffset,zOffset,result);
        return MovementCadenceStack.offer(context,x,y,z,xOffset,zOffset,result);
    }

    public void apply(CalculationContext context, int x, int y, int z, MutableMoveResult result) {
        if (interaction == Interaction.STEP) {
            MovementCadenceStep.price(context,x,y,z,xOffset,zOffset,result);
            // The old step needs a wall four cells ahead. Longer runs
            // might find a full sprint vault or an assisted staircase.
            if (result.cost >= Movement.COST_INF) MovementCadenceStair.price(context,x,y,z,xOffset,zOffset,result);
            return;
        }
        if (interaction == Interaction.WALL) {
            wall(context,x,y,z,result);
            return;
        }
        if (interaction == Interaction.CLIFF) {
            MovementCliffJump.price(context,x,y,z,xOffset,zOffset,result);
            return;
        }
        if (interaction == Interaction.WATERFALL) {
            MovementWaterfall.price(context,x,y,z,xOffset,zOffset,result);
            return;
        }
        if (interaction == Interaction.RUNOFF) {
            MovementCurrentHop.price(context,x,y,z,xOffset,zOffset,result);
            return;
        }
        if (ford) {
            MovementCadenceWade.price(context,x,y,z,xOffset,zOffset,result);
            return;
        }
        if (cadence) {
            MovementCadenceJump.scan(context,x,y,z,xOffset,zOffset,result);
            return;
        }
        if (dynamicXZ || dynamicY) {
            throw new UnsupportedOperationException("Movements with dynamic offset must override `apply`");
        }
        result.x = x + xOffset;
        result.y = y + yOffset;
        result.z = z + zOffset;
        result.cost = cost(context, x, y, z);
    }

    public double cost(CalculationContext context, int x, int y, int z) {
        throw new UnsupportedOperationException("Movements must override `cost` or `apply`");
    }

    // the moves a search can skip outright: ones whose apply provably hands back COST_INF for this context's flags, checked
    // against the same fields the movements check (not the settings, those can move mid search). all of them are dynamicXZ,
    // so numEmptyChunk and exhausted can't tell the difference, only numMovementsConsidered drops. allowJumpAtBuildLimit is
    // y dependent so it stays out of this. With parkour off this also excludes all Cadence landing probes.
    public static Moves[] live(CalculationContext context) {
        boolean jumps = context.allowParkour;
        boolean sprintJumps = jumps && context.canSprint;
        java.util.ArrayList<Moves> out = new java.util.ArrayList<>();
        for (Moves m : values()) {
            String n = m.name();
            boolean dead = m.ford && !context.cadenceWading
                    || m.interaction == Interaction.CLIFF && !context.canJumpWithBucket
                    || m.interaction == Interaction.WATERFALL && !context.cadenceWaterfall
                    || m.interaction == Interaction.RUNOFF && !context.cadenceRunoff
                    || m.interaction == Interaction.STEP && !context.cadenceStep
                    || m.interaction == Interaction.WALL && !context.cadenceWater && !(context.cadenceStep && context.cadenceSpareBlocks()>=2)
                    || m.cadence && (!context.cadenceParkour || m.xOffset*m.zOffset != 0 && !context.cadenceDiagonal)
                    || n.startsWith("PARKOUR_") && !jumps
                    || n.startsWith("NEO_") && !(sprintJumps && context.allowNeos)
                    || n.startsWith("MOMENTUM_") && !(sprintJumps && context.allowMomentumJumps)
                    || n.startsWith("CLIMB_") && !(jumps && context.allowClimbJumps);
            if (!dead) {
                out.add(m);
            }
        }
        return out.toArray(new Moves[0]);
    }
}
