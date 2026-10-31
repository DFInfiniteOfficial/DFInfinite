Darkfall Infinite loading screen pictures
==========================================

Drop the loading pictures here as PNG files:
  * 1536x1024 landscape (3:2) is the native size; 1024x1024 also works (it is centre-cropped to 3:2).
  * Every top-level *.png whose name does not start with "_" is one loading picture (e.g. loading_09_harbour.png).
    Subfolders (_rejected\, _placeholder\) and files starting with "_" are ignored.
  * No text and no logo in the picture: the DARKFALL / INFINITE wordmark, the tagline, the tips and the loading bar
    are drawn by the game on top. Keep the upper-left calm (wordmark), the bottom third darker and calmer (tip + bar),
    and important content away from the outer ~8% left/right (4:3 and 5:4 screens crop the sides, 16:9 crops top and
    bottom). The screen darkens the bottom and the top-left a little anyway, so text stays readable on any picture.
  * If the screen's shape cuts off something important (a moon at the very top), give the picture a crop anchor in
    ..\loading_anchors.txt (e.g. "loading_01_moonlit_keep.png 0.5 0.10" keeps the top).
  * Up to 64 pictures. One is picked at random per load (never the same twice in a row).

After adding, removing or changing pictures (or editing ..\loading_tips.txt), run:

    python -I 32bit\Server\tools\make_loading_art.py --mockups

That writes data\dev\dfdata\texture\dds\gui\dfui\loading\art_NN.dds (+ tips, labels) and fresh mock-ups in
..\loading_mockups\. No Java rebuild: the game counts the pictures when it starts, so a client restart (with the New UI)
shows the new set. Players get the textures with the next patch (rebuild the patch manifest / player package).

Details: Research\Notes\notes\loading_screen.md
