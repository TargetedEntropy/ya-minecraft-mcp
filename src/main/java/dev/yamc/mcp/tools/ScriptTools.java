package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.McpProtocol;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.Expectation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;

/** Running several tool calls as one, as a test: each is checked, and the first that fails ends it. */
final class ScriptTools {
    private ScriptTools() {}

    private static final String NAME = "run_steps";
    private static final int MAX_STEPS = 50;
    private static final Set<String> STEP_KEYS = Set.of("tool", "arguments", "expect", "expect_error", "label");

    static void register(ToolRegistry r) {
        r.add(Tool.destructive(NAME).title("Run steps")
                .desc("Runs a list of tool calls in order, as one test, and stops at the first that fails: for scripted checks of a mod "
                        + "(set up a scene with run_command, act, and check what the game says). Each step is {tool, arguments, "
                        + "expect, expect_error, label}. A step fails if the tool reports an error, or if a value in expect differs "
                        + "from the result: expect maps paths to values, e.g. {\"confirmed\": true, \"items.0.id\": \"minecraft:stone\"}. "
                        + "With expect_error the step must fail, with that text in its error. Each tool runs as if called by itself: "
                        + "with its own checks and settings, and it may act on the game. results has each step's outcome, and the "
                        + "result of the failed one (of all with include_results).")
                .schema(Schema.of().reqObjectArray("steps", "The steps, at most " + MAX_STEPS + ": {tool: name, arguments: {...}, expect: {path: value}, "
                                + "expect_error: text, label: text}. Only tool is required.")
                        .bool("keep_going", "Run the steps after a failed one too (default false).")
                        .bool("include_results", "Include every step's result, not only the failed one's (default false)."))
                .anyThread()
                .handler(a -> ToolResult.json(run(a))));
    }

    /** One step, as it was asked for. */
    private record Step(String tool, JsonObject arguments, @Nullable JsonObject expect, @Nullable String expectError, @Nullable String label) {
        static Step of(JsonElement e, int number) {
            if (!e.isJsonObject()) throw new ToolException("Step " + number + " is not an object.");
            JsonObject o = e.getAsJsonObject();
            for (String key : o.keySet())
                if (!STEP_KEYS.contains(key)) throw new ToolException("Step " + number + " has an unknown member '" + key + "'. A step takes: tool, arguments, expect, expect_error, label.");
            String tool = McpProtocol.str(o, "tool");
            if (tool == null) throw new ToolException("Step " + number + " names no tool.");
            if (tool.equals(NAME)) throw new ToolException("Step " + number + ": " + NAME + " cannot run itself.");
            if (Tools.registry().get(tool) == null) throw new ToolException("Step " + number + ": there is no tool '" + tool + "'.");
            if (o.has("expect") && !o.get("expect").isJsonObject()) throw new ToolException("Step " + number + ": expect must be an object of paths and values.");
            if (o.has("expect") && o.has("expect_error")) throw new ToolException("Step " + number + ": give expect or expect_error, not both.");
            return new Step(tool, McpProtocol.object(o, "arguments"), o.has("expect") ? o.getAsJsonObject("expect") : null,
                    McpProtocol.str(o, "expect_error"), McpProtocol.str(o, "label"));
        }
    }

    private static JsonObject run(Args a) throws Exception {
        JsonElement given = a.raw().get("steps");
        if (given == null || !given.isJsonArray() || given.getAsJsonArray().isEmpty()) throw new ToolException("Give steps: a list of {tool, arguments, ...}.");
        JsonArray list = given.getAsJsonArray();
        if (list.size() > MAX_STEPS) throw new ToolException("At most " + MAX_STEPS + " steps.");
        // All of them are read first, so that a mistake in the last one does not show after the first ones have acted.
        List<Step> steps = new java.util.ArrayList<>();
        for (int i = 0; i < list.size(); i++) steps.add(Step.of(list.get(i), i + 1));
        boolean keepGoing = a.bool("keep_going", false), includeResults = a.bool("include_results", false);

        JsonArray results = new JsonArray();
        int passed = 0, firstFailed = 0;
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            if (Thread.interrupted()) throw new InterruptedException();
            ToolResult result;
            try {
                result = Tools.registry().get(step.tool).run(new Args(step.arguments.deepCopy()));
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) { // a fault in the tool: the steps before it have acted, so their results are kept
                result = ToolResult.text("Tool '" + step.tool + "' failed: " + e, true);
            }
            String text = result.firstText();
            String problem = problem(step, result, text);
            JsonObject o = new JsonObject();
            o.addProperty("step", i + 1);
            o.addProperty("tool", step.tool);
            if (step.label != null) o.addProperty("label", step.label);
            o.addProperty("passed", problem == null);
            if (problem != null) o.addProperty("problem", problem);
            if (problem != null || includeResults) o.add(result.isError() ? "error" : "result", parsed(text));
            results.add(o);
            if (problem == null) passed++;
            else if (firstFailed == 0) firstFailed = i + 1;
            if (problem != null && !keepGoing) break;
        }
        JsonObject o = new JsonObject();
        o.addProperty("passed", firstFailed == 0);
        o.addProperty("steps", steps.size());
        o.addProperty("steps_run", results.size());
        o.addProperty("steps_passed", passed);
        if (firstFailed > 0) o.addProperty("first_failed", firstFailed);
        o.add("results", results);
        return o;
    }

    /** Why a step failed, or null if it passed. */
    @Nullable
    private static String problem(Step step, ToolResult result, String text) {
        if (step.expectError != null) {
            if (!result.isError()) return "it should have failed with '" + step.expectError + "', and worked";
            return text.contains(step.expectError) ? null : "it should have failed with '" + step.expectError + "', and failed with something else";
        }
        if (result.isError()) return "the tool reported an error";
        if (step.expect == null) return null;
        List<String> differences = Expectation.differences(step.expect, parsed(text));
        return differences.isEmpty() ? null : String.join("; ", differences);
    }

    /** A tool's text as JSON if it is, or else as a string. */
    private static JsonElement parsed(String text) {
        try {
            JsonElement e = JsonParser.parseString(text);
            return e.isJsonObject() || e.isJsonArray() ? e : new com.google.gson.JsonPrimitive(text);
        } catch (JsonSyntaxException e) {
            return new com.google.gson.JsonPrimitive(text);
        }
    }
}
