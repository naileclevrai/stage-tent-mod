package com.nailec.stagetents.client;

import com.nailec.stagetents.tent.TentParams;
import com.nailec.stagetents.tent.TentType;

/** Two people with the settings of the same block open: neither may undo what the other did. */
public final class SettingsCheck {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** One screen open on a machine: lift and deck go out together in every packet. */
    private static void live() {
        long t = 1000;
        LiveSetting<Integer> lift = new LiveSetting<>(0);
        LiveSetting<Boolean> deck = new LiveSetting<>(false);
        lift.follow(0, t);
        deck.follow(false, t);
        // Somebody else raises the platform, then the extension is clicked here.
        deck.set(true, t);
        require(lift.follow(12, t), "the platform moved");
        require(lift.get() == 12, "the lift set by the other player is sent back as it is");

        // A slider goes from 12 to 4, then 9. The answer to 4 comes after 9 was sent.
        lift.set(4, t);
        lift.set(9, t + 50);
        require(!lift.follow(4, t + 100) && lift.get() == 9, "a late answer does not undo the last move");
        require(!lift.follow(9, t + 5000) && lift.get() == 9, "the block agrees");
        // The server refused: a block was in the way.
        lift.set(20, t + 6000);
        require(lift.follow(9, t + 6000 + LiveSetting.HOLD_MS) && lift.get() == 9, "a refused value is dropped");
        require(!lift.follow(null, t + 9000) && lift.get() == 9, "no block, no change");
    }

    private static void tent() {
        TentParams base = TentType.FRAME.defaults();
        TentParams mine = base.copy(), theirs = base.copy();
        mine.stripes = !base.stripes;
        theirs.colorA = 0x123456;
        theirs.stage = !base.stage;
        TentParams out = TentParams.merge(base, mine, theirs);
        require(out.stripes == mine.stripes, "what was changed here is kept");
        require(out.colorA == 0x123456 && out.stage == theirs.stage, "what the other player changed is kept");
        require(TentParams.merge(base, base.copy(), theirs).save().equals(theirs.save()), "nothing touched, nothing changes");
        require(TentParams.merge(base, mine, base).save().equals(mine.save()), "alone, the screen decides");
        for (TentType type : TentType.values()) {
            TentParams p = type.defaults().clamp();
            require(TentParams.merge(p, p.copy(), p).save().equals(p.save()), "unchanged " + type);
        }
    }

    public static void main(String[] args) {
        live();
        tent();
        System.out.println("settings: ok");
    }
}
