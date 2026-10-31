"""World-wide QA of the export against the generator's replacement rules (no Unity needed).
Reads the rule tables straight from DFWorldGen.cs and every Export\\<TILE>\\ folder; writes Reports\\qa_export.md."""
import os, re, csv, json, collections

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = str(dfi.UNITY_WORLD)
EXP = os.path.join(ROOT, "Export")
GEN = os.path.join(str(dfi.UNITY), "Project", "Assets", "DFWorld", "Editor", "DFWorldGen.cs")   # the game project (README "Game project")