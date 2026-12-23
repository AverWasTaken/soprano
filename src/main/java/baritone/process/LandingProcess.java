/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.process;

import baritone.Baritone;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.utils.BaritoneProcessHelper;

// a flying build leaves us hovering where it ended, and there's no path from up there ("No path found"). so when the next
// thing wants to walk, this comes down first. somebody who took off on their own stays up like always
public final class LandingProcess extends BaritoneProcessHelper {

    public LandingProcess(Baritone baritone) {
        super(baritone);
    }

    @Override
    public boolean isActive() {
        return ctx.player() != null && ctx.world() != null && baritone.getBuilderProcess().leftHovering();
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        // a bare #goal is active too, and that's not going anywhere
        CustomGoalProcess goal = baritone.getCustomGoalProcess();
        boolean walking = goal.isPathingToGoal() || baritone.getPathingControlManager().otherNonTemporaryActive(goal);
        if (!walking || baritone.getBuilderProcess().isActive() || !baritone.getBuilderProcess().land()) {
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    @Override
    public void onLostControl() {
    }

    @Override
    public String displayName0() {
        return "landing after a flying build";
    }

    // over everything that walks, under #pause and the elytra
    @Override
    public double priority() {
        return -0.4;
    }

    @Override
    public boolean isTemporary() {
        return true;
    }
}
