"""Pack registered Blender frames for the native three-slice renderer and the offline atlas."""
from pathlib import Path
import sys
from PIL import Image

source, target = map(Path, sys.argv[1:])
with Image.open(source/"radio-0.png") as face:
    w, h = face.size
strip = Image.new("RGBA", (w, 7*h))
for i in range(7):
    with Image.open(source/f"radio-{i}.png") as face:
        assert face.size == (w, h)
        strip.paste(face.convert("RGBA"), (0,i*h))
strip.save(target)
