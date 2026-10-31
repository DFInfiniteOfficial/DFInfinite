"""Author server skill files for trainer skills that have a CLIENT file but no SERVER file in the 1048 data (added in later
DF versions), so GameLogic can create them and the tester token / arena max-out grant them (DfMaxOut grants a skill only
when ayo accepts it = server file present, and only when the client has a file).

Each new file is cloned from the closest existing 1048 server skill:
  s_Disabling Blow_<W>   <- s_Power Attack_<W> (+ its damage sub-skill as s_Disabling Blow_<W>_1); client timings
                            (15 s restart, client stamina multiplier, sf_Melee Simple Attack Timer), 60 % of the power
                            attack's magnitude. The "cannot be parried" part is SFDisableParry=TRUE on the skill-tree node,
                            which SFPerformAdvancedEffectFO (jzj) reads for the container skill type.
  s_Disabling Shot       <- s_Archery (+ s_Archery_1) with the client's 15 s restart-blocking timer.
  s_Knockback_Sithras    <- s_Knockback_Sword (Sithra Mastery heir, client stamina 1.01)
  s_Seize_Sithras        <- s_Seize_Sword (sub-skill s_Sieze_Sithras_1, the tree / client spelling)
  racial + other passives <- s_Orkish Toughness format (SFPassiveSkill); the 1048 code already has their effects
                            (lgv / fjr / kme / lai) where they have one.
  s_Bloodcraft / s_Shadecraft <- s_Weaponsmithing (SFCraftingSkillServer; 1048 code has their recipe maps, no recipes yet)

Skipped (no server model in 1048 data): s_Rage, s_Dwarven Perseverance (SFContainerMeleePowerSkill, no example),
s_Digging (SFDiggingSkill), s_Read (SFReadSkill), s_House Recall (player houses).

Usage: python -I Source/tools/gen_missing_server_skills.py [xml-files dir]   (default data/dev/dfdata/xml-files)
Never overwrites an existing file.
"""
import os
import re
import sys

ROOT = sys.argv[1] if len(sys.argv) > 1 else os.path.join("data", "dev", "dfdata", "xml-files")
SRV = os.path.join(ROOT, "server", "skill")
CLI = os.path.join(ROOT, "client", "skill")


def rd(d, name):
    with open(os.path.join(d, name.lower() + ".xml"), encoding="utf-8", newline="") as f:
        return f.read()


def val(text, tag):
    m = re.search(r"<%s>\s*<\w+ Value=\"([^\"]*)\"" % tag, text)
    return m.group(1) if m else None


def setv(text, tag, value, count=1):
    pat = re.compile(r"(<%s>\s*<\w+ Value=\")[^\"]*(\")" % tag)
    new, n = pat.subn(lambda m: m.group(1) + value + m.group(2), text, count=count)
    if n == 0:
        raise SystemExit("tag %s not found" % tag)
    return new


def subs(text, names):
    text = re.sub(r"\s*<SFSubSkillName>\s*<SFString Value=\"[^\"]*\" />\s*</SFSubSkillName>", "", text)
    add = "".join("\n    <SFSubSkillName>\n        <SFString Value=\"%s\" />\n    </SFSubSkillName>" % n for n in names)
    return text.replace("\n</SFSkill>", add + "\n</SFSkill>", 1) if "\n</SFSkill>" in text else text.replace("</SFSkill>", add + "\n</SFSkill>", 1)


def rename_main(text, old, new):
    text = setv(text, "SFSkillName", new)
    return text.replace('<SFString Value="%s" />' % old, '<SFString Value="%s" />' % new)  # blocked-skill name


written, skipped = [], []


def out(name, text):
    p = os.path.join(SRV, name.lower() + ".xml")
    if os.path.exists(p):
        skipped.append(name + " (exists)")
        return
    if not os.path.isfile(os.path.join(CLI, name.lower() + ".xml")) and not re.search(r"_\d$", name):
        raise SystemExit("no client file for " + name)
    with open(p, "w", encoding="utf-8", newline="") as f:
        f.write(text)
    written.append(name)


def sub_clone(src, new):
    t = rd(SRV, src)
    return setv(t, "SFSkillName", new)


# --- Disabling Blow: client weapon name -> server power attack (container, damage sub-skill)
DB = [("Axe", "s_Power Attack_Axe", "s_Power Attack_Axe_1"),
      ("Club", "s_Power Attack_Club", "s_Power Attack_Club_1"),
      ("Greataxe", "s_Power Attack_Greataxe", "s_Power Attack_Greataxe_1"),
      ("Greatclub", "s_Power Attack_Greatclub", "s_Power Attack_Greatclub_1"),
      ("Greatsword", "s_Power Attack_Greatsword", "s_Power Attack_Greatsword_1"),
      ("Knives", "s_Power Attack_Knife", "s_Power Attack_Knife_1"),
      ("Polearm", "s_Power Attack_Polearm", "s_Power Attack_Polearm_1"),
      ("Sithra", "s_Power Attack_Sithra", "s_Sithras_Stab_1"),
      ("Sword", "s_Power Attack_Sword", "s_Power Attack_Sword_sub")]
for w, pa, pa1 in DB:
    name = "s_Disabling Blow_" + w
    cl = rd(CLI, name)
    t = rd(SRV, pa)
    old = val(t, "SFSkillName")
    t = rename_main(t, old, name)
    t = setv(t, "SFBlockingTimerBase", val(cl, "SFBlockingTimerBase"))
    t = setv(t, "SFStaminaMultiplier", val(cl, "SFStaminaMultiplier"))
    t = t.replace('<SFString Value="sf_Melee Timer Attack" />', '<SFString Value="sf_Melee Simple Attack Timer" />')
    for tag in ("SFMagnitudeModifier", "SFMagnitudeSkillModifier"):
        t = setv(t, tag, "%.2f" % (float(val(t, tag)) * 0.6))
    t = subs(t, [name + "_1"])
    out(name, t)
    out(name + "_1", sub_clone(pa1, name + "_1"))

# --- Disabling Shot
cl = rd(CLI, "s_Disabling Shot")
t = rename_main(rd(SRV, "s_Archery"), "s_Archery", "s_Disabling Shot")
t = setv(t, "SFBlockingTimerBase", val(cl, "SFBlockingTimerBase"))
restart = re.search(r"    <SFSkillTimer>\s*<SFSkillTimerName>\s*<SFString Value=\"SkillTimer_Restart_Blocking\" />.*?</SFSkillTimer>\n",
                    cl, re.S).group(0)
i = t.index("    <SFTargetInfo>")
t = t[:i] + restart + t[i:]
t = subs(t, ["s_Disabling Shot_1"])
out("s_Disabling Shot", t)
out("s_Disabling Shot_1", sub_clone("s_Archery_1", "s_Disabling Shot_1"))

# --- Sithras knockback / seize
for kind, sub1, stam in (("Knockback", "s_Knockback_Sithras_1", None), ("Seize", "s_Sieze_Sithras_1", None)):
    name = "s_%s_Sithras" % kind
    cl = rd(CLI, name)
    t = rename_main(rd(SRV, "s_%s_Sword" % kind), "s_%s_Sword" % kind, name)
    t = t.replace('<SFString Value="s_Sword Mastery" />', '<SFString Value="s_Sithra Mastery" />')
    t = setv(t, "SFStaminaMultiplier", val(cl, "SFStaminaMultiplier"))
    t = setv(t, "SFBlockingTimerBase", val(cl, "SFBlockingTimerBase"))
    t = subs(t, [sub1])
    out(name, t)
    out(sub1, sub_clone("s_%s_Sword_1" % kind, sub1))

# --- passives
PASSIVE = ["s_Alfar Resilience", "s_Dwarven Durability", "s_Dwarven Steelmaster", "s_Elfsight", "s_Human Ingenuity",
           "s_Human Willpower", "s_Mahirim Huntspeed", "s_Mirdain Insight", "s_Orkish Brutality", "s_Industry", "s_Spotter"]
base = rd(SRV, "s_Orkish Toughness")
for n in PASSIVE:
    if val(rd(CLI, n), "SFSkillClassName") != "SFPassiveSkill":
        raise SystemExit(n + " is not passive on the client")
    out(n, setv(base, "SFSkillName", n))

# --- alignment crafting
for n in ("s_Bloodcraft", "s_Shadecraft"):
    cl = rd(CLI, n)
    t = setv(rd(SRV, "s_Weaponsmithing"), "SFSkillName", n)
    t = re.sub(r"\s*<SFXPHeir>(?:(?!</SFXPHeir>).)*?s_Trueforge Weapon.*?</SFXPHeir>", "", t, flags=re.S)
    out(n, t)

print("written %d: %s" % (len(written), ", ".join(written)))
if skipped:
    print("skipped: " + ", ".join(skipped))
