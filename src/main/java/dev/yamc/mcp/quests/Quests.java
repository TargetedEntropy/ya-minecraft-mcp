package dev.yamc.mcp.quests;

import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.mcp.ToolException;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Optional;

/**
 * Loads the quest integration only when its mod is installed. Nothing else may name the integration's class: it is
 * loaded by name, so builds without it (and games without the mod) never link against the mod. If the mod changed in a
 * way we do not handle, Java only notices when a method is first used, so every call is also guarded.
 */
public final class Quests {
    private Quests() {}

    private static final String MOD_ID = "ftbquests";
    private static final String IMPL = "dev.yamc.mcp.integration.ftbquests.FtbQuestSource";
    /** The oldest release whose every method the integration uses is there (checked against each release's jar). */
    //? if <1.21.2
    static final String MINIMUM = "2101.1.19";
    //? if >=1.21.2 <26.1
    /*static final String MINIMUM = "2111.1.0";*/
    //? if >=26.1
    /*static final String MINIMUM = "26.1.2.1";*/

    /**
     * Whether quests can be read, worked out once.
     *
     * @param source  null when they cannot
     * @param version the installed FTB Quests release, or "" when it is not installed
     * @param reason  why they cannot, or "" when they can
     */
    private record State(@Nullable QuestSource source, String version, String reason) {
        static State off(String version, String reason) {
            return new State(null, version, reason);
        }
    }

    private static volatile @Nullable State state;

    /** Whether quests can be read: the mod is installed and supported. */
    public static boolean available() {
        return state().source() != null;
    }

    /**
     * What the player's quest book shows. Client thread.
     *
     * @throws ToolException saying why, when quests cannot be read or the player's progress has not arrived yet
     */
    public static QuestRules.Book book() {
        State s = state();
        if (s.source() == null) throw new ToolException(s.reason());
        Optional<QuestBook> raw;
        try {
            raw = s.source().read();
        } catch (LinkageError e) {
            throw new ToolException(broken(s, e));  // a release that breaks a read turns the tools off, not every call
        }
        return QuestRules.apply(raw.orElseThrow(() ->
                new ToolException("The player's quest progress has not arrived from the server yet. Ask again in a moment.")));
    }

    private static State state() {
        State s = state;
        if (s != null) return s;
        synchronized (Quests.class) {
            if (state == null) state = load();
            return state;
        }
    }

    private static State load() {
        String version = YamcMcp.platform().mods().stream().filter(m -> m.id().equals(MOD_ID)).map(m -> m.version()).findFirst().orElse("");
        if (version.isEmpty()) return State.off(version, "FTB Quests is not installed.");
        if (!atLeast(version, MINIMUM)) {
            String reason = "FTB Quests " + version + " is too old: the quest tools need " + MINIMUM + " or later.";
            YamcMcp.LOGGER.warn(reason);
            return State.off(version, reason);
        }
        try {
            return new State((QuestSource) Class.forName(IMPL).getDeclaredConstructor().newInstance(), version, "");
        } catch (ClassNotFoundException e) {
            return State.off(version, "This build of the mod has no FTB Quests support (only the Minecraft versions FTB Quests is released for do).");
        } catch (ReflectiveOperationException | LinkageError e) {
            YamcMcp.LOGGER.warn("FTB Quests {} could not be used; the quest tools are off", version, e);
            return State.off(version, unsupported(version));
        }
    }

    /** Turns the quest tools off after a read failed to link; returns why. */
    private static String broken(State failed, LinkageError e) {
        String reason = unsupported(failed.version());
        synchronized (Quests.class) {
            if (state == failed) {
                state = State.off(failed.version(), reason);
                YamcMcp.LOGGER.warn("FTB Quests {} changed in a way this mod does not handle; the quest tools are off", failed.version(), e);
            }
        }
        return reason;
    }

    private static String unsupported(String version) {
        return "FTB Quests " + version + " is not supported by this version of the mod.";
    }

    /** Whether a version is the minimum or later, comparing its numbers in turn ("2101.1.9" is before "2101.1.19"). */
    static boolean atLeast(String version, String minimum) {
        long[] v = numbers(version), m = numbers(minimum);
        for (int i = 0; i < Math.max(v.length, m.length); i++) {
            long a = i < v.length ? v[i] : 0, b = i < m.length ? m[i] : 0;
            if (a != b) return a > b;
        }
        return true;
    }

    private static long[] numbers(String version) {
        return Arrays.stream(version.split("[^0-9]+")).filter(x -> !x.isEmpty())
                .mapToLong(x -> x.length() > 18 ? Long.MAX_VALUE : Long.parseLong(x)).toArray();
    }
}
