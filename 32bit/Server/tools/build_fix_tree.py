import subprocess,shutil,os,sys,re
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
root = dfi.DECOMPILES.as_posix()   # java_*, build, logs (old Source)
TOOLS = dfi.SERVER_TOOLS32.as_posix()
os.chdir(root)
src='java_merged_pkg'; T='java_merged_pkg_fix'
shutil.rmtree(T,ignore_errors=True); shutil.copytree(src,T)
open('build/sources_%s.txt'%T,'w').write(open('build/sources_%s.txt'%src).read().replace(src+'/',T+'/'))
subprocess.run(['python','-I',TOOLS+'/add_bridges.py',T],check=True)
for it in range(1,9):
    subprocess.run(['bash',TOOLS+'/jc.sh','build/classes_fixchain','logs/javac_fixchain%d.log'%it,'build/sources_%s.txt'%T],check=True,stdout=subprocess.DEVNULL)
    out=subprocess.run(['python','-I',TOOLS+'/errstat.py','logs/javac_fixchain%d.log'%it],capture_output=True,text=True).stdout.strip()
    print('iter',it,out,flush=True)
    r=subprocess.run(['python','-I',TOOLS+'/apply_generic_fixes.py','logs/javac_fixchain%d.log'%it],capture_output=True,text=True)
    print(' ',r.stdout.strip(),r.stderr.strip()[:300],flush=True)
    if r.stdout.strip().endswith(' 0'): break
