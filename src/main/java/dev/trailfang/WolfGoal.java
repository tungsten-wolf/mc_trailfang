package dev.trailfang;

import com.destroystokyo.paper.entity.ai.Goal;
import java.util.function.BooleanSupplier;
import org.bukkit.entity.Wolf;

/**
 * Base for every TrailFang mob goal. The server calls goals outside the plugin's own tick, so this
 * is where their time is measured and where an error pauses one wolf instead of reaching the
 * server's entity tick. Subclasses implement the methods without the server's names.
 */
abstract class WolfGoal implements Goal<Wolf> {
    private final Companion pet;

    WolfGoal(Companion pet) {
        this.pet = pet;
    }

    abstract boolean canStart();

    boolean canContinue() {
        return this.canStart();
    }

    void begin() {
    }

    abstract void run();

    void end() {
    }

    @Override
    public final boolean shouldActivate() {
        return this.ask(this::canStart);
    }

    @Override
    public final boolean shouldStayActive() {
        return this.ask(this::canContinue);
    }

    @Override
    public final void start() {
        this.guard(this::begin);
    }

    @Override
    public final void tick() {
        this.guard(this::run);
    }

    /** Runs even for a paused wolf, so that a path it was following is stopped. */
    @Override
    public final void stop() {
        this.timed(this::end);
    }

    private boolean ask(BooleanSupplier question) {
        if (this.pet.paused) {
            return false;
        }
        AiTimer.Part outer = AiTimer.enter(AiTimer.Part.GOALS);
        try {
            return question.getAsBoolean();
        } catch (RuntimeException | LinkageError ex) {
            this.pet.app.pause(this.pet, ex);
            return false;
        } finally {
            AiTimer.leave(outer);
        }
    }

    private void guard(Runnable work) {
        if (!this.pet.paused) {
            this.timed(work);
        }
    }

    private void timed(Runnable work) {
        AiTimer.Part outer = AiTimer.enter(AiTimer.Part.GOALS);
        try {
            work.run();
        } catch (RuntimeException | LinkageError ex) {
            this.pet.app.pause(this.pet, ex);
        } finally {
            AiTimer.leave(outer);
        }
    }
}
