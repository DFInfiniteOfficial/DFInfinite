r"""Darkfall Infinite - replacement world music (the 89 tracks in data\dev\dfdata\audio\ambience) with the ElevenLabs Music API.

Reuses gen_loading_music.py (key handling, crossfaded OGG loop). Output goes to a staging folder; nothing in the
game data is replaced by this script (see stage_world_music.py for that).
  Out: Source\music_replacements\<original name>.mp3 / .ogg   (same base name as the game file it would replace)

Where the tracks are used: data\dev\dfdata\xml-files\zones\env_music_settings.xml (per area and time of day).
Every original is 184-392 s long, so all replacements are 150 s crossfaded loops; STINGERS (name -> seconds, no loop
crossfade) is the hook for short cues and is empty.

Usage: python -I gen_world_music.py [--only "human,orks"] [--seconds 150] [--dry-run]
Existing MP3s are skipped, so a failed or interrupted run simply resumes. A billing/quota/auth error stops the run.
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_loading_music as G  # noqa: E402

OUT = os.path.join(G.CLIENT_SRC, "music_replacements")

STYLE = ("Grim dark fantasy soundtrack for a harsh, unforgiving full-loot PvP world where death is constant. Bleak, "
         "brooding and oppressive, never heroic or uplifting, never bright: low registers, minor and modal keys, "
         "dissonance, dread and tension, a sense of danger and loss. Orchestral and dark ambient, instrumental only, "
         "no vocals with lyrics, steady level, no sudden ending, suitable for seamless looping.")

TRACKS = {
    # --- approved reference tracks (do not change) ---
    "human": "Human lands theme. Weary and grim: cold low strings, a mournful solo horn carrying a stern, worn melody "
             "over a war-ravaged land, tolling bell in the distance, muffled snare like a funeral march, a low wordless "
             "male choir rising briefly then falling away. Minor key, no resolution, 70 BPM.",
    "orks": "Ork lands theme. Savage and menacing: pounding heavy war drums and log drums, growling detuned low brass, "
            "distorted bowed bass, harsh guttural wordless chanting, rattling bones and chains, an oppressive grinding "
            "riff that keeps building threat. Minor key, 88 BPM.",
    "moonlit night": "Night in the wilds. Cold, lonely and threatening: deep sub drone, sparse dissonant string "
                     "clusters, a hollow distant flute fragment, creaking wood and wind, faraway wolf howls, a low horn "
                     "that sounds like a warning. Something is hunting you. Very sparse, 55 BPM.",
    # --- race starting-area themes ---
    "alfar": "Alfar lands theme. Cold, cruel and aristocratic: bowed glass and crystalline harmonics, a thin wordless "
             "female choir in close dissonant intervals, plucked harp with a brittle edge, slow cold strings, a sense of "
             "ancient arrogant beauty rotting from within. Minor modal, 64 BPM.",
    "dwarves": "Dwarven halls theme. Heavy and stony: deep brass chorale in parallel fifths, slow anvil and hammer "
               "strikes, bowed bass, low throat-chant male voices without words, echoing cavern reverb, relentless "
               "grinding weight like a mine under siege. Minor key, 66 BPM.",
    "mahirim": "Mahirim lands theme. Predatory and feral: hand drums and frame drums in a prowling uneven rhythm, a "
               "keening reed duduk, rasping bowed string, rattles and bone clacks, low animal growls blended into the "
               "drone, a hunted, dry and merciless mood. Phrygian mode, 82 BPM.",
    "mirdain": "Mirdain lands theme. Secretive and sinister: hushed hand percussion, a hollow bamboo flute weaving "
               "slow chromatic lines, plucked lute with a bent, detuned sound, whispering wordless voices, dark pulsing "
               "drone, a feeling of ritual and being watched. Harmonic minor, 74 BPM.",
    # --- the rest of the ambience library ---
    "adagio fairissisimo": "Cold grey dawn over a dead battlefield. Very slow adagio for solo cello and low strings, a "
                           "bleak sparse melody, dust and wind underneath, no warmth. Minor, 48 BPM.",
    "alone in the moon": "Lonely night. Pale hollow drone, a single distant bowed note, faint high glassy tones like "
                         "moonlight on a graveyard, cold wind, no melody, nothing moves but dread. 40 BPM, very sparse.",
    "alpha": "Oppressive dark ambient drone. Slowly pulsing sub bass, grinding low synth and string layers shifting "
             "like tectonic plates, distant metallic scrapes, steady and heavy, no melody. 50 BPM.",
    "amazonia sunrise": "Humid jungle at dawn but menacing. Insect drone, distant unseen animal calls, low wooden "
                        "marimba pulses, slow bowed bass, mist and rot, something watching from the canopy. Minor, 58 BPM.",
    "amazonia sunset": "Jungle at dusk, threatening. Swelling insect chorus, dull log-drum heartbeat, creaking branches, "
                       "dissonant low strings, a distant horn call that is answered by silence. Minor, 56 BPM.",
    "ambient gamelan": "Dark gamelan. Slow detuned gongs and metallophones in a sparse irregular pattern, deep gong "
                       "swells, bowed rebab drone, an eerie temple of the dead. Slendro-like minor, 52 BPM.",
    "ancient extinction": "The end of an old world. Enormous slow drones, a long dying bone flute, deep brass swells like "
                          "a collapsing sky, low rumbles and cracking stone. No melody, 36 BPM, crushing and sorrowful.",
    "angel morph": "A fallen divine presence. Distorted choir clusters bending out of tune, cold organ swells, slow "
                   "downward glissandi, stained glass shattering in the distance. Dissonant, 54 BPM.",
    "anguish machine": "Suffering machinery. Grinding gears and iron groans, slow mechanical pulse, tormented bowed "
                       "metal screeching like voices, low industrial drone, relentless. 60 BPM.",
    "apparitions in the piano 1": "Haunted piano. Sparse detuned upright piano notes in empty space, heavy reverb tails, "
                                  "faint whispers and cold string pads, ghostly and unresolved. Minor, 44 BPM.",
    "apparitions on the end": "Ghosts at the end of the road. Reversed piano swells, distant moaning wordless voices, "
                              "slow bell tones fading, thin high strings, a lingering sense of the dead. 42 BPM.",
    "astral phenomenon": "Something wrong in the night sky. Slow cold shimmering pads, glassy dissonant overtones, deep "
                         "sub drone, an unnatural slow rise and fall, awe turned to dread. 46 BPM.",
    "barren world 2": "Wind-scoured wasteland. One low sustained note, howling wind textures, dry rattling debris, a "
                      "distant hollow bone flute, utter desolation. 40 BPM, extremely sparse.",
    "battle of mordor": "Massed war. Thundering war drums, snarling low brass ostinato, stabbing strings, harsh "
                        "male war-chant without words, clanging iron. Relentless and brutal, minor, 104 BPM.",
    "battle of mordor_2": "Siege assault. Slower and heavier than a charge: huge taiko hits, grinding low brass, "
                          "tolling war bells, rising choir shouts, dread before a slaughter. Minor, 84 BPM.",
    "bell of unlikely harmonics": "A great iron bell tolling slowly with strange inharmonic overtones, the sound bending "
                                  "and decaying into cold drones, sparse and funereal. 38 BPM.",
    "big moana": "The cold open ocean. Long heaving low swells, deep brass and cello rising like waves, distant "
                 "foghorn-like horn, wind and creaking hull, vast and indifferent. Minor, 50 BPM.",
    "blam drone": "Heavy industrial menace. Huge slow impact hits with long decaying tails over a pulsing sub drone, "
                  "metallic scrapes, no melody, like footsteps of something enormous. 48 BPM.",
    "blow by": "Winds passing over a lonely ridge. Slow sweeping filtered wind textures, low horn fragments carried "
               "away, distant creaks, cold and empty. Barely any rhythm, 45 BPM.",
    "bombay revealed": "Dark eastern ritual. Droning tanpura-like strings, a mournful bowed sarangi line in a "
                       "microtonal minor scale, soft hand drum pulse, incense-heavy and foreboding. 60 BPM.",
    "bowing the temple": "Ritual in a ruined temple. Bowed cymbals and gongs, resonant singing bowls out of tune, "
                         "deep chant-like drone, echoing stone space. Slow, ceremonial, ominous. 42 BPM.",
    "cb blown tubes": "Deep breathing tubes and contrabass. Blown pipes and a didgeridoo-like drone, low rhythmic "
                      "breaths, wood knocks, a primal and uneasy mood. 56 BPM.",
    "celtic morning": "Bleak celtic highlands in mist. A lonesome low whistle, slow bodhran, drone of uilleann-like "
                      "pipes, cold fiddle fragments, a grieving tune with no hope. Minor, 68 BPM.",
    "chaotic vibes strech": "Unstable and disturbing. Stretched, warping string textures sliding in pitch, scattered "
                            "metallic clicks, swelling dissonant clusters, no steady pulse, nerves on edge. Slow.",
    "choral reef": "Drowned cathedral. A slow submerged wordless choir in muffled low harmonies, bubbling textures, "
                   "distant bell, dark water pressure. Minor, 46 BPM.",
    "city lights": "Distant ruined city at night. Cold slow synth-string pulses, faint far-off echoing metal, low hum "
                   "of decay, a lonely mournful horn, nothing alive. Minor, 62 BPM.",
    "comet star": "A cold omen in the sky. Sparse high glassy tones over a deep sub drone, long silences, slow "
                  "shimmering strings, ominous and still. 40 BPM.",
    "constant growth": "Creeping dread that never stops growing. A low drone slowly swelling in layers, strings "
                       "stacking dissonant notes one by one, subtle pulse building tension. 52 BPM.",
    "constellations growing": "Bleak night sky. Slowly emerging cold chimes and sparse harp over deep strings, "
                              "dissonant stacked pads rising slowly, lonely and vast. Minor, 50 BPM.",
    "crawling underworld creatures": "Things in the dark beneath the earth. Skittering and scraping textures, wet "
                                     "clicks, deep cavern rumbles, low dissonant tremolo strings, creeping dread. 58 BPM.",
    "cryogenic freeze": "Frozen wastes. Cracking ice sounds, brittle high bowed harmonics, deep frozen drone, slow "
                        "wind, lifeless cold. No melody, 38 BPM.",
    "crystal cloud": "Eerie glassy mist. Slow glass harmonica tones, whispering high choir pad, low drone beneath, "
                     "pale and haunted rather than pretty. Minor, 44 BPM.",
    "crystaline": "Frozen crystal caverns. Icy bell-like tones with long decays, brittle plucks, deep cold drone, "
                  "slow dissonant glass chords. 42 BPM, sparse and dangerous.",
    "dark clouds over oslo 2": "Nordic storm gathering. Heavy low strings, tagelharpa growl, rolling thunderous drums, "
                               "bitter wind, grim brass chords in a slow march. Minor, 72 BPM.",
    "dawn over the amazon 1": "Jungle dawn in a hostile green hell. Layers of insects and distant calls, slow low wooden "
                              "pulses, mournful bowed bass, thick humid dread rather than beauty. 56 BPM.",
    "deep didge": "Primal deep drone. A huge didgeridoo-like drone with slow rhythmic overblows, low frame drums, "
                  "sub rumble, ancient and threatening. 54 BPM.",
    "deep wash 1": "Dark sea of sound. Slow rolling waves of low string and synth texture, filtered noise swells, deep "
                   "sub pressure, no rhythm, drowning in dread. 40 BPM.",
    "delay pong": "Cold echoing space. Sparse single plucked notes bouncing through long dark delays, deep drone "
                  "underneath, something unseen in the hall. Minor, 58 BPM.",
    "disoriented": "Confusion and fear. Swirling detuned strings, panning whispers, slow stuttering low pulses, "
                   "unstable pitch bends, no safe ground. 50 BPM.",
    "divine eternity": "A cruel cold heaven. Slow massive organ chords, hollow distant choir, tolling bell, "
                       "overwhelming and merciless, minor-key grandeur without comfort. 46 BPM.",
    "drowning": "Sinking under black water. Muffled low drones, bubbling and slow pressure swells, a faint sunken "
                "bell, a muted choir fading away, hopeless. 36 BPM.",
    "dynamic violence": "Brutal conflict. Fast pounding drums, ripping low strings and brass hits, harsh metallic "
                        "percussion, aggressive but dark and relentless. Minor, 120 BPM.",
    "elation station": "Hollow, twisted joy. A broken music-box melody slowed and detuned, cold wavering pads, sparse "
                       "bell plucks, joy gone sour, uneasy. Minor, 66 BPM.",
    "emerging vision": "A dark revelation. Slow swelling strings out of silence, low brass chords entering, ominous "
                       "choir pad, a rising sense of doom. Minor, 58 BPM.",
    "emperor constantine": "A fallen empire's funeral march. Slow processional brass and snare, mournful low horns, "
                           "tolling timpani, a stern and weary theme, ruins of old glory. Minor, 62 BPM.",
    "epileptic seizure": "Nervous breakdown. Stuttering, glitching percussion and flickering string tremolos at "
                         "moderate volume, jagged unstable rhythm over a dark drone, unsettling but not painfully harsh. 90 BPM.",
    "esturial drone": "Tidal estuary at dusk. Slow low drone swelling like a tide, distant gulls turned to eerie "
                      "cries, creaking wood, a muffled bell buoy, damp and bleak. 44 BPM.",
    "evolving sines": "Pure tones slowly moving. Deep sine drones beating against each other, slow cold harmonic "
                      "shifts, hypnotic and uneasy, sub bass presence. No melody, 40 BPM.",
    "for whm the bell tolls": "A slow funeral bell tolling for the dead. Deep bell strokes with long decay, low brass "
                              "chorale, muffled drums, grim and solemn. Minor, 48 BPM.",
    "gamelan wheel": "Turning cycle of dark metallophones. Interlocking detuned gamelan patterns slowly rotating, "
                     "low gongs, bowed drone, ritualistic and eerie. 64 BPM.",
    "genetic animals": "Mutated beasts in the dark. Low guttural animal-like textures, bowed bass growls, irregular "
                       "bone percussion, eerie squealing high strings. Unsettling, 62 BPM.",
    "genetic experiments": "A twisted laboratory of flesh. Wet squelching textures, dissonant string clusters, slow "
                           "mechanical pulses, whispering distorted voices, clinical horror. 56 BPM.",
    "ghost in the secret city 1": "Haunted hidden city. Cold echoing pads, distant whispers, sparse hollow flute, slow "
                                  "footsteps-like drums, ghosts in empty streets. Minor, 52 BPM.",
    "ghost in the secret city 2": "Haunted hidden city, deeper in. Lower and darker: choral drone, scraping stone, "
                                  "faint distant bell, creeping strings, a presence follows you. Minor, 48 BPM.",
    "glow warms": "Endless dark ambient for the central lands. Slow ember-like drones in low strings and soft pads, "
                  "faint far-off horn calls, grim and watchful, a dying warmth with no comfort. Minor, 50 BPM, very steady.",
    "granular garden": "A poisoned garden. Tiny crackling granular textures like dry leaves, slow drifting dissonant "
                       "pads, plucked glassy tones, withered and eerie. 48 BPM.",
    "hell choir hit 1": "Infernal choir. Heavy slow dissonant male and female wordless choir hits and swells, deep "
                        "drums, brass blasts, abyssal and terrifying. Minor, 52 BPM.",
    "high garbage noise": "Decay and static. Thin high metallic noise textures, rusty creaks, crumbling debris, low "
                          "dull drone below, bleak junkyard of the dead. No melody, 50 BPM.",
    "impennding rumbles": "Impending doom. Deep rolling rumbles and distant thunder, slow low timpani rolls, "
                          "brass swells building but never breaking, the storm that is coming. 44 BPM.",
    "inner ear thumping": "Pounding pulse in the head. Slow deep heartbeat bass thumps, high thin tinnitus tones, "
                          "muffled breathing, rising anxiety. 60 BPM.",
    "inner thoughts": "Grim introspection. Sparse solo piano and low cello, restrained and cold, long pauses, "
                      "a bitter slow theme in minor, faint drone behind it. 54 BPM.",
    "invation": "Invasion at the gates. Ominous marching low drums, rising brass fanfare fragments in minor, snare "
                "rolls, dissonant strings stabbing, a horde approaching. 92 BPM.",
    "lamenting whales texture": "Whalesong in the black deep. Long mournful low sliding tones like whales, deep "
                                "ocean pressure drones, faint sonar pings, haunting and lonely. 36 BPM.",
    "liquid bowers": "Dripping caves. Slow water-like plucks and resonances, dark pools, deep drones beneath, "
                     "echoing cold stone, eerie and damp. 46 BPM.",
    "mercury rising": "Rising dread. A low drone with a slowly climbing metallic tone, sparse tense strings, steady "
                      "pulsing heartbeat, unresolved tension. Minor, 66 BPM.",
    "metalic glitch probes": "Cold mechanical dread. Sparse metallic ticks, scanning glitchy pings, deep bass "
                             "drone, dissonant string swells, something probing in the dark. 70 BPM.",
    "moving some air": "Lonely breathing wind. Slow shifting airy textures, a faint low flute, soft sweeping "
                       "pads, bleak open space, quiet menace. 42 BPM.",
    "nightmare flute cue": "A nightmare. A breathy distorted flute playing a broken, creeping minor melody over low "
                           "dissonant strings and sub drone, sudden quiet, cold. 50 BPM.",
    "odd neighbors planet": "Alien and wrong. Strange bending metallic tones, slow pulsing sub bass, eerie "
                            "whistling harmonics, unfamiliar and cold. 48 BPM.",
    "resonating wood balls": "Hollow wooden resonances. Slow hollow wooden knocks and marimba-like tones with long "
                             "dark decays, deep drum, creaking, ritual and uneasy. 56 BPM.",
    "resonation cycles": "Hypnotic dread. Looping low resonant bowed tones cycling and layering, slow filtered "
                         "swells, steady sub heartbeat, trance-like and ominous. 58 BPM.",
    "scary trinidad": "Three-voiced horror. Three slow interlocking dissonant lines on low strings, muted brass and "
                      "wordless voices, tolling bell, creeping crawling menace. Minor, 54 BPM.",
    "secret society hit": "Hidden cult. Hushed ritual chanting without words, heavy slow drum hits, ominous low "
                          "organ, whispered textures, candles and conspiracy. Minor, 60 BPM.",
    "shimmering chimes 3min": "Cold chimes in a dead place. Slow sparse wind chimes and glass bells with long decay "
                              "over a deep dark drone, hollow and haunting. 40 BPM.",
    "shivering timbers": "A wrecked ship in a storm. Creaking timbers, groaning wood, low strings sliding, distant "
                         "thunder and wind, a drowned bell, fear. Minor, 52 BPM.",
    "silver in the sky": "A cold moon omen over the sea. Sparse harp and glass tones, long low strings, distant "
                         "echoing horn, wind and still dread. Minor, 48 BPM.",
    "space tournament": "A cruel tournament of the alfar. Cold ceremonial processional with metallic percussion, "
                        "sharp plucked harp, slow brass calls, merciless and sinister. Minor, 78 BPM.",
    "sterling glass scraper": "Scraping glass and metal. Slow bowed glass and scraped cymbals, rasping harmonics "
                              "over a low drone, cold and uncomfortable, sparse. 44 BPM.",
    "the shadow of death": "Death approaching. Heavy slow funeral drums, deep choir drone, low strings and sparse "
                           "bells, a cold final dread that grows. Minor, 46 BPM.",
    "tonal water drops 1": "Dark cavern water. Sparse tonal water drops echoing in vast stone space, faint drone, "
                           "occasional low bowed note. Eerie, 42 BPM.",
    "tonal water drops 2": "Drips in a deeper cavern. Slower drops with longer reverb, hollow tonal pings, "
                           "rumbling distant drone, cold stillness. 38 BPM.",
    "wiggling reversing bowl": "Strange ritual. Wobbling reversed singing-bowl tones, swelling backwards resonances, "
                               "deep drone, uneasy slow pulses, occult and unnerving. 46 BPM.",
}

# Short cues: name -> seconds, generated at that length and NOT loop-crossfaded (make_loop would eat 8 s of them).
# Every original is 184-392 s, so this is empty; the hook stays for later additions.
STINGERS = {}


def api_call(key, body, tries=6):
    """POST /music with backoff on transient errors; billing/quota/auth errors stop the whole run."""
    url = G.API + "/music?output_format=mp3_44100_192"
    for i in range(tries):
        req = urllib.request.Request(url, data=json.dumps(body).encode(), method="POST")
        req.add_header("xi-api-key", key)
        req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=600) as r:
                return r.read()
        except urllib.error.HTTPError as ex:
            detail = ex.read()[:500].decode("utf-8", "replace")
            if ex.code in (401, 402, 403) or "quota" in detail.lower() or "credit" in detail.lower():
                raise SystemExit("BILLING/QUOTA/AUTH STOP, HTTP %s: %s" % (ex.code, detail))
            if ex.code in (429, 500, 502, 503, 504):
                wait = 30 * (i + 1)
                print("transient HTTP %s, retry in %d s" % (ex.code, wait), flush=True)
                time.sleep(wait)
                continue
            raise SystemExit("HTTP %s: %s" % (ex.code, detail))
        except (urllib.error.URLError, TimeoutError, ConnectionError) as ex:
            wait = 30 * (i + 1)
            print("network error %s, retry in %d s" % (ex, wait), flush=True)
            time.sleep(wait)
    raise SystemExit("gave up after %d tries" % tries)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="")
    ap.add_argument("--seconds", type=float, default=150)
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    os.makedirs(OUT, exist_ok=True)
    G.OUT = OUT
    G.STYLE = STYLE
    key = G.load_key()
    names = [n.strip() for n in a.only.split(",") if n.strip()] or list(TRACKS)
    for name in names:
        mp3 = os.path.join(OUT, name + ".mp3")
        if not (os.path.isfile(mp3) and os.path.getsize(mp3) > 10000):
            secs = STINGERS.get(name, a.seconds)
            body = {"prompt": STYLE + " " + TRACKS[name], "music_length_ms": int(secs * 1000), "model_id": "music_v1",
                    "force_instrumental": True}
            if a.dry_run:
                print("would generate %s: %d s" % (name, secs))
                continue
            audio = api_call(key, body)
            if len(audio) < 10000:
                raise SystemExit("suspiciously small answer for %s (%d bytes)" % (name, len(audio)))
            with open(mp3, "wb") as f:
                f.write(audio)
            print("made  %s.mp3  %.0f KB" % (name, len(audio) / 1024), flush=True)
            time.sleep(3)
        if name not in STINGERS and not os.path.isfile(mp3[:-4] + ".ogg"):
            G.make_loop(mp3)


if __name__ == "__main__":
    main()
