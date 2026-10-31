import sys, glob, os
from PIL import Image
files = sys.argv[2:]; out = sys.argv[1]
ims = [Image.open(f).convert("RGB").resize((640,360)) for f in files]
cols = 2; rows = (len(ims)+1)//2
S = Image.new("RGB", (640*cols, 360*rows))
for i, im in enumerate(ims): S.paste(im, ((i%cols)*640, (i//cols)*360))
S.save(out)
