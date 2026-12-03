"""Rebuild the offline map from Natural Earth v5.1.2 ne_50m_admin_0_map_units.geojson (public domain).

Source: https://github.com/nvkelso/natural-earth-vector/tree/v5.1.2/geojson
Pass the downloaded GeoJSON as the first argument. Flag artwork is the project's existing flag-icons collection.
"""
import json
import re
import shutil
import sys
from pathlib import Path
from PIL import Image, ImageDraw

root = Path(__file__).resolve().parents[1]
plates = root / "core-ui/src/main/assets/instrument"
flags = root / "desktop-app/src/main/resources/flags"
size = (2160, 1080)
base = Image.new("RGB", size, "#102429")
draw = ImageDraw.Draw(base)
for x in range(0, size[0], 90):
    draw.line((x, 0, x, size[1]), fill="#213238")
for y in range(0, size[1], 90):
    draw.line((0, y, size[0], y), fill="#213238")
areas = {}
for item in json.loads(Path(sys.argv[1]).read_bytes())["features"]:
    props, geo = item["properties"], item["geometry"]
    polys = geo["coordinates"] if geo["type"] == "MultiPolygon" else [geo["coordinates"]]
    for polygon in polys:
        for n, ring in enumerate(polygon):
            points = [((lon+180)*6, (90-lat)*6) for lon, lat in ring]
            draw.polygon(points, fill="#3a514e" if n == 0 else "#102429", outline="#263e3d")
    code = props["ISO_A2_EH"]
    if props["GU_A3"] == "KOS": code = "XK"
    if not re.fullmatch("[A-Z]{2}", code): continue
    score = (props["GU_A3"] == props["ADM0_A3"], float(props.get("POP_EST") or 0))
    if code not in areas or score > areas[code][0]:
        areas[code] = (score, props["LABEL_Y"], props["LABEL_X"])
base.resize((1440,720),Image.Resampling.LANCZOS).save(plates/"route-world.png", optimize=True)
files = sorted(p for p in (flags/"4x3").glob("*.png") if re.fullmatch("[a-z]{2}",p.stem))
sprite = Image.new("RGBA",(16*48,((len(files)+15)//16)*36))
lines = []
for index, path in enumerate(files):
    with Image.open(path) as flag:
        sprite.paste(flag.convert("RGBA").resize((48,36),Image.Resampling.LANCZOS), ((index%16)*48,(index//16)*36))
    code = path.stem.upper()
    position = areas.get(code)
    lines.append(f"{code}\t{index}" + (f"\t{position[1]:.3f}\t{position[2]:.3f}" if position else ""))
sprite.save(plates/"country-flags.png",optimize=True)
(root/"core-routing/src/main/resources/map-regions.tsv").write_text("\n".join(lines)+"\n",encoding="ascii")
shutil.copyfile(flags/"LICENSE-flag-icons.txt",plates/"LICENSE-flag-icons.txt")
print("Country positions:",len(areas),"flag tiles:",len(lines))
