/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.utils.accessor;

/** LocalPlayer's remaining double-tap window, in client ticks. */
public interface ILocalPlayer {
    int baritone$getSprintTriggerTime();
    void baritone$clearSprintTriggerTime();
}
