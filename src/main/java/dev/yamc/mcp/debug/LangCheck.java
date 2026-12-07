package dev.yamc.mcp.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compares one language's translations with a reference language's. No Minecraft classes, so it can be unit tested. */
public final class LangCheck {
    private LangCheck() {}

    /** What the game looks for in a translation. It only supports %s and %2$s (numbered) and %% (a plain percent sign). */
    private static final Pattern FORMAT = Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z%]|$)");
    /** When it loads a lang file, the game turns %d, %2$d, %.1f ... into %s and %2$s (Language.loadFromJson). */
    private static final Pattern NUMBER_FORMAT = Pattern.compile("%(\\d+\\$)?[\\d.]*[df]");

    /** A translation that uses other arguments than the reference: the game would show the wrong values, or none. */
    public record Mismatch(String key, List<Integer> reference, List<Integer> translation) {}

    /**
     * @param missing      keys of the reference this language lacks (the game shows the reference's text, or the key)
     * @param extra        keys this language has but the reference does not: often renamed or removed keys
     * @param empty        keys whose translation is blank where the reference's is not
     * @param arguments    keys whose translation uses other format arguments
     * @param badFormat    keys whose translation has a format the game does not support (%x, a lone % at the end ...):
     *                     it then shows the text as written, without the values
     */
    public record Result(String language, int keys, List<String> missing, List<String> extra, List<String> empty,
                         List<Mismatch> arguments, List<String> badFormat) {
        public boolean clean() {
            return missing.isEmpty() && extra.isEmpty() && empty.isEmpty() && arguments.isEmpty() && badFormat.isEmpty();
        }
    }

    public static Result compare(String language, Map<String, String> reference, Map<String, String> translations) {
        List<String> missing = new ArrayList<>(), extra = new ArrayList<>(), empty = new ArrayList<>(), bad = new ArrayList<>();
        List<Mismatch> arguments = new ArrayList<>();
        for (String key : new TreeSet<>(reference.keySet())) {
            String ref = loaded(reference.get(key)), raw = translations.get(key);
            if (raw == null) {
                missing.add(key);
                continue;
            }
            String text = loaded(raw);
            if (text.isBlank() && !ref.isBlank()) {
                empty.add(key);  // reported once: not also as using other arguments
                continue;
            }
            if (badFormat(text)) bad.add(key);
            else if (!badFormat(ref)) {
                List<Integer> want = arguments(ref), got = arguments(text);
                if (!want.equals(got)) arguments.add(new Mismatch(key, want, got));
            }
        }
        for (String key : new TreeSet<>(translations.keySet())) if (!reference.containsKey(key)) extra.add(key);
        return new Result(language, translations.size(), missing, extra, empty, arguments, bad);
    }

    /** A translation as the game keeps it after loading the file. */
    static String loaded(String text) {
        return NUMBER_FORMAT.matcher(text).replaceAll("%$1s");
    }

    /** The argument numbers (from 1) a translation uses, in order and without repeats. */
    static List<Integer> arguments(String text) {
        TreeSet<Integer> used = new TreeSet<>();
        Matcher m = FORMAT.matcher(text);
        int next = 0;
        while (m.find()) {
            if (!"s".equals(m.group(2))) continue;
            used.add(m.group(1) != null ? Integer.parseInt(m.group(1)) : ++next);
        }
        return List.copyOf(used);
    }

    /** Whether the game would refuse the text, as it does for anything but %s, %n$s and %%. */
    static boolean badFormat(String text) {
        Matcher m = FORMAT.matcher(text);
        while (m.find()) if (!"s".equals(m.group(2)) && !"%%".equals(m.group())) return true;
        return false;
    }
}
