package dev.yamc.mcp.packs;

import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.packs.PackFile.Kind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PackFileTest {
    @Test
    void anIdIsKeptAndIsAnAssetUnlessAskedOtherwise() {
        assertEquals(new PackFile(Kind.ASSETS, "mymod:models/item/gear.json"), PackFile.parse(" mymod:models/item/gear.json ", null));
        assertEquals(new PackFile(Kind.DATA, "mymod:recipe/gear.json"), PackFile.parse("mymod:recipe/gear.json", Kind.DATA));
        assertEquals(new PackFile(Kind.ASSETS, "textures/item/x.png"), PackFile.parse("textures/item/x.png", null));
    }

    @Test
    void aFullPathSaysItsKind() {
        assertEquals(new PackFile(Kind.ASSETS, "mymod:models/item/gear.json"), PackFile.parse("assets/mymod/models/item/gear.json", null));
        assertEquals(new PackFile(Kind.DATA, "mymod:recipe/gear.json"), PackFile.parse("data/mymod/recipe/gear.json", null));
        assertEquals(new PackFile(Kind.DATA, "mymod:recipe/gear.json"), PackFile.parse("data/mymod/recipe/gear.json", Kind.DATA));
    }

    @Test
    void aFolderNamedLikeAKindIsNotAFullPathInAnId() {
        assertEquals(new PackFile(Kind.ASSETS, "mymod:data/gear.json"), PackFile.parse("mymod:data/gear.json", null));
        assertEquals(new PackFile(Kind.ASSETS, "database/gear.json"), PackFile.parse("database/gear.json", null));
    }

    @Test
    void refusesAnotherKindAndPathsWithoutAFile() {
        assertThrows(ToolException.class, () -> PackFile.parse("data/mymod/recipe/gear.json", Kind.ASSETS));
        assertThrows(ToolException.class, () -> PackFile.parse("assets/mymod", null));
        assertThrows(ToolException.class, () -> PackFile.parse("assets/mymod/", null));
        assertThrows(ToolException.class, () -> PackFile.parse("assets//gear.json", null));
    }
}
