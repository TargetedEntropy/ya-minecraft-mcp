package dev.yamc.mcp.quests;

import dev.yamc.mcp.YamcMcp;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.function.Function;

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

    private static boolean loaded;
    private static @Nullable QuestSource source;
    private static String unavailable = "";

    /** Whether quests can be read: the mod is installed and supported. */
    public static synchronized boolean available() {
        return source() != null;
    }

    /** Why quests cannot be read, or "" when they can. */
    public static synchronized String unavailableReason() {
        source();
        return unavailable;
    }

    /**
     * What the player's quest book shows, or empty when quests cannot be read (see {@link #unavailableReason}). Client thread.
     */
    public static Optional<QuestRules.Book> book() {
        return use(QuestSource::read).map(QuestRules::apply);
    }

    /** Runs a read; a mod version that breaks it turns the quest tools off instead of failing every call. */
    private static <T> Optional<T> use(Function<QuestSource, T> read) {
        QuestSource s;
        synchronized (Quests.class) {
            s = source();
        }
        if (s == null) return Optional.empty();
        try {
            return Optional.of(read.apply(s));
        } catch (LinkageError e) {
            broken(e);
            return Optional.empty();
        }
    }

    private static @Nullable QuestSource source() {
        if (loaded) return source;
        loaded = true;
        Optional<String> version = YamcMcp.platform().mods().stream().filter(m -> m.id().equals(MOD_ID)).map(m -> m.version()).findFirst();
        if (version.isEmpty()) {
            unavailable = "FTB Quests is not installed.";
            return null;
        }
        if (!atLeast(version.get(), MINIMUM)) {
            unavailable = "FTB Quests " + version.get() + " is too old: the quest tools need " + MINIMUM + " or later.";
            YamcMcp.LOGGER.warn(unavailable);
            return null;
        }
        try {
            source = (QuestSource) Class.forName(IMPL).getDeclaredConstructor().newInstance();
        } catch (ClassNotFoundException e) {
            unavailable = "This build of the mod has no FTB Quests support (only the Minecraft versions FTB Quests is released for do).";
        } catch (ReflectiveOperationException | LinkageError e) {
            unavailable = "FTB Quests " + version.get() + " is not supported by this version of the mod.";
            YamcMcp.LOGGER.warn("FTB Quests {} could not be used; the quest tools are off", version.get(), e);
        }
        return source;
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
        return java.util.Arrays.stream(version.split("[^0-9]+")).filter(x -> !x.isEmpty())
                .mapToLong(x -> x.length() > 18 ? Long.MAX_VALUE : Long.parseLong(x)).toArray();
    }

    private static synchronized void broken(LinkageError e) {
        if (source == null) return;
        source = null;
        String version = YamcMcp.platform().mods().stream().filter(m -> m.id().equals(MOD_ID)).map(m -> m.version()).findFirst().orElse("?");
        unavailable = "FTB Quests " + version + " is not supported by this version of the mod.";
        YamcMcp.LOGGER.warn("FTB Quests {} changed in a way this mod does not handle; the quest tools are off", version, e);
    }
}
