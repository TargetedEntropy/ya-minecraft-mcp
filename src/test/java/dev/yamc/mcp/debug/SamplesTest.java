package dev.yamc.mcp.debug;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SamplesTest {
    private final Samples samples = new Samples(Set.of("create", "jei", "flywheel"));

    private static StackTraceElement f(String cls, String method) {
        return new StackTraceElement(cls, method, null, -1);
    }

    private static StackTraceElement inModule(String module, String cls) {
        return new StackTraceElement(null, module, null, cls, "tick", null, -1);
    }

    @Test
    void codeIsMatchedToModsOnlyWhenItIsClear() {
        assertEquals("create", samples.mod(f("com.simibubi.create.Foo", "tick")));
        assertEquals("create", samples.mod(f("net.minecraft.world.level.Level", "handler$abc000$create$onTick")));
        assertEquals("jei", samples.mod(inModule("jei", "mezz.Foo")));
        assertNull(samples.mod(f("net.minecraft.world.level.Level", "tick")));
        assertNull(samples.mod(f("net.minecraft.world.level.Level", "handler$abc000$unknown$onTick")));
        assertNull(samples.mod(f("dev.create.flywheel.Foo", "tick"))); // two mod ids
        assertNull(samples.mod(f("some.library.create", "run"))); // a class name, not a package
    }

    @Test
    void waitingForTheScreenIsNotBusy() {
        samples.add(new StackTraceElement[]{f("org.lwjgl.system.JNI", "invokePV"), f("org.lwjgl.glfw.GLFW", "glfwSwapBuffers"), f("net.minecraft.A", "b")});
        samples.add(new StackTraceElement[]{f("org.lwjgl.system.JNI", "callV"), f("org.lwjgl.opengl.GL11C", "nglDrawElements")});
        assertEquals(50, samples.json(5).get("waiting_percent").getAsDouble());
    }

    @Test
    void gameCodeCountsForTheModThatCallsIt() {
        samples.add(new StackTraceElement[]{f("java.util.HashMap", "get"), f("net.minecraft.A", "b"), f("com.simibubi.create.Foo", "tick"), f("net.minecraft.A", "run")});
        samples.add(new StackTraceElement[]{f("net.minecraft.A", "b"), f("net.minecraft.A", "b")});
        samples.add(new StackTraceElement[]{f("jdk.internal.misc.Unsafe", "park"), f("com.simibubi.create.Foo", "tick")});
        samples.add(new StackTraceElement[0]); // the thread has ended
        JsonObject o = samples.json(10);
        assertEquals(3, o.get("samples").getAsInt());
        assertEquals(33.3, o.get("waiting_percent").getAsDouble());
        assertEquals(2, o.getAsJsonArray("busy_in").size());
        JsonObject create = o.getAsJsonArray("busy_in").get(0).getAsJsonObject();
        assertEquals("com.simibubi.create", create.get("code").getAsString());
        assertEquals("create", create.get("mod").getAsString());
        assertEquals(50, create.get("percent").getAsDouble());
        JsonObject method = o.getAsJsonArray("methods").get(0).getAsJsonObject();
        assertEquals("net.minecraft.A.b", method.get("method").getAsString()); // the JDK call counts for its caller
        assertEquals(100, method.get("percent").getAsDouble());
        for (var e : o.getAsJsonArray("methods_including_calls"))
            assertEquals(50, e.getAsJsonObject().get("percent").getAsDouble()); // A.b is in every sample, so it is left out
    }
}
