"""Finding your way and reading what the server sent: portals, crops, books, the scoreboard and commands."""


def run(h):
    x, y, z = h.area()
    crops(h, x, y, z)
    books(h)
    scoreboard(h)
    commands(h)
    portals(h, x, y, z)


def version(h):
    """The Minecraft version of the build, as numbers: (1, 21, 1) or (26, 1, 2)."""
    return tuple(int(n) for n in h.game.node.split("-")[0].split("."))


def crops(h, x, y, z):
    h.do(f"fill {x + 2} {y - 1} {z} {x + 3} {y - 1} {z} minecraft:farmland",
         f"setblock {x + 2} {y} {z} minecraft:wheat[age=7]", f"setblock {x + 3} {y} {z} minecraft:wheat[age=3]",
         f"setblock {x - 2} {y} {z} minecraft:sweet_berry_bush[age=2]")
    h.until("the crops are there", lambda: h.call("block_at", x=x - 2, y=y, z=z)["id"] == "minecraft:sweet_berry_bush"
            and h.call("block_at", x=x + 3, y=y, z=z)["id"] == "minecraft:wheat")
    c = h.call("crop_check", radius=6)
    by = {e["crop"]: e for e in c["crops"]}
    wheat, berries = by.get("minecraft:wheat", {}), by.get("minecraft:sweet_berry_bush", {})
    h.check("crop_check counts ready and growing wheat by stage",
            wheat.get("total") == 2 and wheat.get("ready") == 1 and wheat.get("by_stage") == {"3": 1, "7": 1}, c)
    h.check("crop_check says sweet berries with berries are ready", berries.get("ready") == 1, c)
    h.check("crop_check lists where the ready ones are, nearest first",
            [(r["crop"], r["x"]) for r in c["ready"]] == [("minecraft:wheat", x + 2), ("minecraft:sweet_berry_bush", x - 2)]
            or [(r["crop"], r["x"]) for r in c["ready"]] == [("minecraft:sweet_berry_bush", x - 2), ("minecraft:wheat", x + 2)], c)
    only = h.call("crop_check", radius=6, crop="minecraft:wheat")
    h.check("crop_check filters by crop", [e["crop"] for e in only["crops"]] == ["minecraft:wheat"], only)
    h.refuses("crop_check", "Unknown block", crop="minecraft:carrot")
    h.refuses("crop_check", "not a crop", crop="minecraft:stone")
    h.do(f"fill {x - 2} {y} {z} {x + 3} {y} {z} minecraft:air", f"fill {x + 2} {y - 1} {z} {x + 3} {y - 1} {z} minecraft:grass_block")


def books(h):
    h.do("clear @s")
    h.refuses("book_read", "holds no written book")
    page = '"First page"' if version(h) < (1, 21, 5) else "First page"
    h.do('give @s minecraft:writable_book[writable_book_content={pages:["draft one","draft two"]}]')
    h.until("the book and quill", lambda: h.call("book_read")["kind"] == "book_and_quill")
    b = h.call("book_read")
    h.check("book_read reads a book and quill's pages",
            [p["text"] for p in b["items"]] == ["draft one", "draft two"] and b["page_count"] == 2, b)
    h.do("clear @s", "give @s minecraft:written_book[written_book_content={title:\"Smoke\",author:\"Tester\",pages:['"
         + page.replace("'", "\\'") + "']}]")
    h.until("the written book", lambda: h.call("book_read")["kind"] == "written_book")
    b = h.call("book_read")
    h.check("book_read reads a written book's title, author and pages",
            b["title"] == "Smoke" and b["author"] == "Tester" and b["items"][0]["text"] == "First page"
            and b["generation"] == "original", b)
    h.do("clear @s")


def scoreboard(h):
    h.do("scoreboard objectives add smoke_score dummy \"Smoke score\"", "scoreboard players set @s smoke_score 5",
         "scoreboard players set #hidden smoke_score 9", "scoreboard objectives setdisplay sidebar smoke_score",
         "team add smoke_team", "team join smoke_team @s")
    s = h.call("scoreboard")
    obj = next((o for o in s["objectives"] if o["name"] == "smoke_score"), {})
    h.check("scoreboard lists the objective, where it is shown, and the player's score and team",
            s["source"] == "integrated_server" and obj.get("shown_in") == ["sidebar"] and obj.get("display_name") == "Smoke score"
            and s["player"]["scores"].get("smoke_score") == 5 and s["player"].get("team") == "smoke_team", s)
    o = h.call("scoreboard", objective="smoke_score")
    h.check("scoreboard lists an objective's scores, highest first, with hidden holders marked",
            [(e["holder"], e["value"], e.get("hidden", False)) for e in o["items"]][:2] == [("#hidden", 9, True), ("Dev", 5, False)]
            or [(e["value"], e.get("hidden", False)) for e in o["items"]][:2] == [(9, True), (5, False)], o)
    c = h.until("the client's scoreboard", lambda: h.call("scoreboard", source="client")["player"]["scores"].get("smoke_score") == 5
                and h.call("scoreboard", source="client"))
    h.check("scoreboard source=client has the shown objective", c["source"] == "client", c)
    h.refuses("scoreboard", "No objective", objective="no_such_objective")
    h.do("scoreboard objectives remove smoke_score", "team remove smoke_team")


def commands(h):
    c = h.call("commands", query="gamer")
    h.check("commands finds gamerule with its usage",
            [e["name"] for e in c["items"]] == ["gamerule"] and c["items"][0]["usage"].startswith("/gamerule"), c)
    t = h.call("commands", command="/scoreboard objectives")
    h.check("commands lists every way to complete a command", "/scoreboard objectives list" in t["items"], t)
    h.refuses("commands", "No command", command="no_such_command")


def portals(h, x, y, z):
    # Far from where other groups make portals: one of theirs in the Nether would be found for this one.
    z += 400
    h.tp(x, y, z)
    px, pz = x + 4, z + 4  # the frame: 4 wide (x), 5 high, at z = pz
    nether = "execute in minecraft:the_nether run"
    h.do(f"fill {px} {y} {pz} {px + 3} {y + 4} {pz} minecraft:obsidian", f"fill {px + 1} {y + 1} {pz} {px + 2} {y + 3} {pz} minecraft:air",
         f"setblock {px + 1} {y + 1} {pz} minecraft:fire")
    h.until("the portal is lit", lambda: h.call("block_at", x=px + 1, y=y + 1, z=pz)["id"] == "minecraft:nether_portal")
    h.refuses("portal_link", "Give x and z", y=70)
    first = h.call("portal_link", x=px + 1, y=y + 1, z=pz)
    to = first["to"]
    h.check("portal_link gives the matching place in the Nether (x and z divided by 8)",
            to["dimension"] == "minecraft:the_nether" and to["x"] == (px + 1) // 8 and to["z"] == pz // 8
            and first["search_radius"] == 16, first)
    h.check("portal_link says no portal is there yet", first.get("existing_portal") is False, first)

    # A portal at the matching place in the Nether, which should pair with this one.
    nx, ny, nz = to["x"], 40, to["z"]
    h.do(f"{nether} forceload add {nx - 8} {nz - 8} {nx + 8} {nz + 8}")
    try:  # forceloaded chunks stay loaded for every later group unless removed
        def loaded():  # forceloaded chunks load (and generate) over the next ticks
            seq = h.call("run_command", command=f'{nether.replace(" run", "")} if loaded {nx} {ny} {nz} run tellraw @s "nether-loaded"')["seq"]
            return h.call("wait_for_event", types=["system_message"], contains="nether-loaded", since=seq, timeout_seconds=2)["matched"]

        h.until("the Nether chunks are loaded", loaded, timeout=60)
        h.do(f"{nether} fill {nx - 1} {ny - 1} {nz - 2} {nx + 4} {ny + 5} {nz + 2} minecraft:air",
             f"{nether} fill {nx} {ny} {nz} {nx + 3} {ny + 4} {nz} minecraft:obsidian",
             f"{nether} fill {nx + 1} {ny + 1} {nz} {nx + 2} {ny + 3} {nz} minecraft:air",
             f"{nether} setblock {nx + 1} {ny + 1} {nz} minecraft:fire")
        second = h.until("the Nether portal is found", lambda: (r := h.call("portal_link", x=px + 1, y=y + 1, z=pz))
                         .get("existing_portal") and r)
        uses = second["uses"]
        h.check("portal_link finds the Nether portal and that it leads back here",
                uses["dimension"] == "minecraft:the_nether" and nx + 1 <= uses["x"] <= nx + 2 and uses["z"] == nz
                and second.get("leads_back_here") is True, second)
    finally:
        h.do(f"{nether} forceload remove {nx - 8} {nz - 8} {nx + 8} {nz + 8}")
    h.do(f"fill {px} {y} {pz} {px + 3} {y + 4} {pz} minecraft:air", f"{nether} fill {nx} {ny} {nz} {nx + 3} {ny + 4} {nz} minecraft:air")
