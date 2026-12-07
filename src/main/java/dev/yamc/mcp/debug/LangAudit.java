package dev.yamc.mcp.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.util.ClientThread;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;

import java.io.Reader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Compares a namespace's translations in every language with a reference language, reading the lang files of the
 * loaded resource packs (assets/&lt;namespace&gt;/lang/&lt;language&gt;.json). Packs on top override single keys, as in
 * the game. Any thread: only finding the files uses the client thread, so parsing many large files does not stall the game.
 */
public final class LangAudit {
    private LangAudit() {}

    private static final String DIR = "lang", SUFFIX = ".json";
    /** Examples of missing keys per language in the overview. */
    private static final int EXAMPLES = 5;

    /** One language's translations, merged over the packs that have its file, and what could not be read. */
    private record Language(Map<String, String> entries, Set<String> packs, List<String> unreadable) {}

    public static JsonObject run(String namespace, String reference, String only, int limit) throws Exception {
        if (namespace.isEmpty()) throw new ToolException("Give a namespace (mod id).");
        Map<String, Language> languages = read(namespace);
        if (languages.isEmpty())
            throw new ToolException("No lang files for '" + namespace + "' in the loaded resource packs (assets/" + namespace
                    + "/lang/*.json). Check the mod id with mods_list.");
        String ref = reference.toLowerCase(Locale.ROOT);
        Language base = languages.get(ref);
        if (base == null) throw new ToolException("No " + ref + " translations for '" + namespace + "'. Languages: " + languages.keySet());
        String target = only.toLowerCase(Locale.ROOT);
        if (!target.isEmpty() && !languages.containsKey(target))
            throw new ToolException("No " + target + " translations for '" + namespace + "'. Languages: " + languages.keySet());
        if (target.equals(ref))
            throw new ToolException(ref + " is the reference: pass another language, or another reference to compare it with.");

        JsonObject o = new JsonObject();
        o.addProperty("namespace", namespace);
        o.addProperty("reference", ref);
        o.addProperty("reference_keys", base.entries().size());
        LangCheck.Result self = LangCheck.compare(ref, base.entries(), base.entries());
        if (!self.badFormat().isEmpty()) o.add("reference_bad_format", strings(self.badFormat(), limit));
        JsonArray list = new JsonArray();
        languages.forEach((code, lang) -> {
            if (code.equals(ref) || !target.isEmpty() && !code.equals(target)) return;
            LangCheck.Result r = LangCheck.compare(code, base.entries(), lang.entries());
            list.add(target.isEmpty() ? summary(r, lang) : details(r, lang, limit));
        });
        o.add("languages", list);
        if (target.isEmpty()) o.addProperty("note", "Counts only, with a few missing keys each; pass language for the full lists. "
                + "bad_format: the game shows that text as written, without its values (it supports %s, %1$s and %%, and turns "
                + "%d and %f into %s).");
        return o;
    }

    private static Map<String, Language> read(String namespace) throws Exception {
        Map<ResourceLocation, List<Resource>> files = ClientThread.call(() -> Minecraft.getInstance().getResourceManager()
                .listResourceStacks(DIR, id -> id.getNamespace().equals(namespace) && id.getPath().endsWith(SUFFIX)));
        Map<String, Language> out = new TreeMap<>();
        files.forEach((id, stack) -> {
            String path = id.getPath();
            String code = path.substring(DIR.length() + 1, path.length() - SUFFIX.length()).toLowerCase(Locale.ROOT);
            if (code.contains("/")) return;  // only lang/<language>.json is read by the game
            Language lang = out.computeIfAbsent(code, c -> new Language(new LinkedHashMap<>(), new LinkedHashSet<>(), new ArrayList<>()));
            for (Resource r : stack) {  // bottom pack first, so packs on top win
                lang.packs().add(r.sourcePackId());
                try (Reader in = r.openAsReader()) {
                    for (Map.Entry<String, JsonElement> e : JsonParser.parseReader(in).getAsJsonObject().entrySet()) {
                        if (e.getValue().isJsonPrimitive()) lang.entries().put(e.getKey(), e.getValue().getAsString());
                        else lang.unreadable().add(r.sourcePackId() + ": " + e.getKey() + " is not text");
                    }
                } catch (Exception e) {
                    lang.unreadable().add(r.sourcePackId() + ": " + e.getMessage());
                }
            }
        });
        return out;
    }

    private static JsonObject summary(LangCheck.Result r, Language lang) {
        JsonObject j = head(r, lang);
        j.addProperty("missing", r.missing().size());
        j.addProperty("extra", r.extra().size());
        j.addProperty("empty", r.empty().size());
        j.addProperty("wrong_arguments", r.arguments().size());
        j.addProperty("bad_format", r.badFormat().size());
        if (!r.missing().isEmpty()) j.add("missing_examples", strings(r.missing(), EXAMPLES));
        return j;
    }

    private static JsonObject details(LangCheck.Result r, Language lang, int limit) {
        JsonObject j = head(r, lang);
        list(j, "missing", r.missing(), limit);
        list(j, "extra", r.extra(), limit);
        list(j, "empty", r.empty(), limit);
        list(j, "bad_format", r.badFormat(), limit);
        JsonArray args = new JsonArray();
        r.arguments().stream().limit(limit).forEach(m -> {
            JsonObject x = new JsonObject();
            x.addProperty("key", m.key());
            x.add("reference_uses", ints(m.reference()));
            x.add("translation_uses", ints(m.translation()));
            args.add(x);
        });
        j.add("wrong_arguments", args);
        if (r.arguments().size() > limit) j.addProperty("wrong_arguments_not_listed", r.arguments().size() - limit);
        return j;
    }

    private static JsonObject head(LangCheck.Result r, Language lang) {
        JsonObject j = new JsonObject();
        j.addProperty("language", r.language());
        j.addProperty("keys", r.keys());
        j.addProperty("clean", r.clean() && lang.unreadable().isEmpty());
        j.add("packs", strings(List.copyOf(lang.packs()), Integer.MAX_VALUE));
        if (!lang.unreadable().isEmpty()) j.add("unreadable", strings(lang.unreadable(), EXAMPLES));
        return j;
    }

    private static void list(JsonObject j, String name, List<String> items, int limit) {
        j.add(name, strings(items, limit));
        if (items.size() > limit) j.addProperty(name + "_not_listed", items.size() - limit);
    }

    private static JsonArray strings(List<String> items, int limit) {
        JsonArray a = new JsonArray();
        items.stream().limit(limit).forEach(a::add);
        return a;
    }

    private static JsonArray ints(List<Integer> items) {
        JsonArray a = new JsonArray();
        items.forEach(a::add);
        return a;
    }
}
