package com.usermanagement.api.ai;

import com.usermanagement.api.users.Tier;
import com.usermanagement.api.users.User;

/**
 * What a user needs before a tool may run. Checked by ToolRegistry BEFORE {@code run} (like TierCheck for endpoints).
 * Later projects add more kinds here (e.g. a linked account) without touching the tools that don't need them.
 */
public sealed interface Requirement {

    boolean metBy(User user);

    /** Short text for the UI and the model, e.g. "PRO"; null when there is no requirement. */
    String describe();

    static Requirement none() {
        return new None();
    }

    static Requirement tier(Tier tier) {
        return new TierAtLeast(tier);
    }

    /** Everyone signed in may use the tool. */
    record None() implements Requirement {
        @Override
        public boolean metBy(User user) {
            return true;
        }

        @Override
        public String describe() {
            return null;
        }
    }

    /** The user's tier must include {@code tier} (PRO includes FREE), same rule as Tier.includes / TierCheck. */
    record TierAtLeast(Tier tier) implements Requirement {
        @Override
        public boolean metBy(User user) {
            return user.tier().includes(tier);
        }

        @Override
        public String describe() {
            return tier.name();
        }
    }
}