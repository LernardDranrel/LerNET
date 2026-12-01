"""Build the offline Light Guide atlas from the checked browser and Compose captures."""

import argparse
import json
from concurrent.futures import ThreadPoolExecutor
from io import BytesIO
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent.parent.parent
CATALOG = ROOT / "renders"
DESKTOP = REPO / "desktop-app/build"
ANDROID_PREFIX = "reports/ui/"


def variant(title, *shots):
    return title, shots


def android_entries():
    return [
        ("vpn", "Подключение и состояния VPN", "Подключение", [
            variant("Подключено", "mobile-home.png", "states/phone-connected-full.png"),
            variant("Выключено", "states/phone-off.png", "states/phone-off-full.png"),
            variant("Запуск", "states/phone-connecting.png", "states/phone-connecting-full.png"),
            variant("Нет ответа", "states/phone-error-timeout.png", "states/phone-error-full.png"),
            variant("Туннель держим", "mobile-home-all-configs-down.png", "states/phone-holding-full.png",
                    "states/phone-hold-jammed-full.png", "states/phone-hold-silent-full.png"),
            variant("Нет конфигов", "states/phone-no-configs.png"),
            variant("Локальный прокси", "states/phone-proxy-connected-full.png"),
            variant("Ожидание бюджета проверок", "states/phone-budget-wait-full.png"),
            variant("Строки состояния", "states/phone-strips-hold.png"),
        ]),
        ("library", "Конфиги, папки и подписки", "Подключение", [
            variant("Папки и конфиги", "states/phone-drawer.png", "android-expert/03-drawer.png"),
            variant("Подписка", "states/phone-drawer-subscription.png", "android-expert/05-configs-subscription.png"),
            variant("Копирование конфига", "android-expert/07-subscription-config-copy.png"),
            variant("Каналы", "android-expert/02-configs-channels.png"),
        ]),
        ("expert", "Разделы Эксперта", "Маршруты", [
            variant("Пульт", "android-expert-v2-pult.png", "android-expert/01-pult.png"),
            variant("Схема", "android-expert-v2-schema.png"),
            variant("Конфиги", "android-expert-v2-configs.png", "android-expert/02-configs.png"),
            variant("Проверка пути", "android-expert-v2-rules.png"),
            variant("События", "android-expert-v2-events.png", "android-expert/04-events.png"),
            variant("Первый вход", "android-expert-v2-splash.png"),
        ]),
        ("expert-dns", "DNS Эксперта", "Маршруты", [
            variant("Свой сервер", "android-dns-form.png"),
            variant("Ошибка IPv4", "android-dns-invalid.png"),
        ]),
        ("rules", "Ветви и редактор правила", "Маршруты", [
            variant("Список", "android-branch-list.png"),
            variant("Схема", "android-branch-map.png"),
            variant("Вложенный путь", "android-branch-deep-path.png"),
            variant("Поиск по схеме", "android-branch-search.png"),
            variant("Форма правила", "android-branch-editor.png"),
        ]),
        ("network", "Сеть устройства", "Сеть устройства", [
            variant("Обзор", "android-network-overview.png"),
            variant("DNS и источник", "android-network-dns-explanation.png"),
            variant("Необычные значения", "android-network-unusual.png"),
            variant("Изменения снимка", "android-network-changes.png"),
        ]),
        ("settings", "Настройки и прокси", "Настройки", [
            variant("Свойства локального прокси", "mobile-settings-proxy.png"),
        ]),
    ]


def title_hash(text):
    value = 0
    for character in text:
        value = (31 * value + ord(character)) & 0xFFFFFFFF
    return value - 2**32 if value >= 2**31 else value


def windows_entries():
    def frame(name):
        return "light-guide-preview/" + name + ".png"

    def workspace(title, file=None):
        key = file or title_hash(title)
        return variant(title, f"expert-ui-review/workspace-1440-{key}.png",
                       f"expert-ui-review/workspace-1040-{key}.png")

    def observation(title, suffix):
        return variant(title, *(f"observation-previews/network-{width}{suffix}.png" for width in (1240, 560)))

    return [
        ("controls", "Кнопка и рубильник", "Подключение", [
            variant("Состояния", frame("windows-controls"), frame("compact-controls")),
            variant("Таймаут с удержанием туннеля", frame("windows-expert")),
        ]),
        ("expert", "Разделы Эксперта", "Маршруты", [
            workspace("Пульт", "overview"), workspace("Схема"), workspace("Конфиги"),
            workspace("Проверка пути"), workspace("События"), workspace("Защита и DNS"),
        ]),
        ("expert-dns", "DNS Эксперта", "Маршруты", [
            variant("DNS исходной сети", frame("windows-dns-system")),
            variant("Свой сервер", frame("windows-dns-form")),
            variant("Ошибка IPv4", frame("windows-dns-invalid")),
        ]),
        ("workspace", "Состояния рабочей области", "Маршруты", [
            variant("Ошибка чтения", "expert-ui-review/workspace-fail-one-banner.png"),
            variant("Повышенный масштаб", "expert-ui-review/workspace-scaled-guard.png"),
        ]),
        ("network", "Сеть устройства", "Сеть устройства", [
            observation("Обзор", ""), observation("Сведения об источнике", "-explanation"),
            observation("Интерфейсы", "-adapters-guide"), observation("DNS", "-dns-guide"),
            observation("Маршруты", "-routes"), observation("Сравнение снимков", "-comparison"),
        ]),
    ]


def write_webp(image, destination, **options):
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_suffix(".webp.tmp")
    try:
        quality = options.pop("quality", 89)
        image.save(temporary, "WEBP", quality=quality, method=4, **options)
        temporary.replace(destination)
    finally:
        temporary.unlink(missing_ok=True)


def encode(image, destination, max_width=None, **options):
    if max_width and image.width > max_width:
        image.thumbnail((max_width, 10000), Image.Resampling.LANCZOS)
    if image.mode == "RGBA":
        background = Image.new("RGBA", image.size, "#111728")
        background.alpha_composite(image)
        image = background
    write_webp(image.convert("RGB"), destination, **options)


def copy_design_item(raw, name):
    relative = Path(name).relative_to("images")
    source = raw / relative.with_suffix(".png")
    with Image.open(source) as image:
        encode(image, CATALOG / name, quality=94, lossless=relative.parts[1] == "switch-profile")


def copy_animation(raw, animation):
    target = CATALOG / animation["image"]
    source = raw / Path(animation["image"]).relative_to("images").with_suffix("")
    images = []
    for frame in sorted(source.glob("*.png")):
        with Image.open(frame) as image:
            images.append(image.convert("RGB"))
    assert len(images) >= 5 and len({image.size for image in images}) == 1, source
    durations = [animation["intervalMs"]] * (len(images) - 1) + [animation.get("holdMs", 1050)]
    write_webp(images[0], target, save_all=True, append_images=images[1:], duration=durations, loop=0)
    with Image.open(target) as animation_image:
        assert animation_image.is_animated, target


def add_native(data, zip_path):
    with ZipFile(zip_path) as android:
        for platform, entries in (("windows", windows_entries()), ("android", android_entries())):
            for key, title, group, variants in entries:
                modes = []
                for index, (label, shots) in enumerate(variants, start=1):
                    frames = []
                    for number, name in enumerate(shots, start=1):
                        relative = f"images/{platform}/compose/{key}-{index}-{number}.webp"
                        if platform == "windows":
                            source = DESKTOP / name
                        else:
                            source = BytesIO(android.read(ANDROID_PREFIX + name))
                        with Image.open(source) as image:
                            if len(shots) == 1:
                                caption = "Рендер Compose"
                            elif platform == "windows":
                                caption = f"Ширина {image.width}"
                            else:
                                caption = f"Кадр {number}"
                            encode(image, CATALOG / relative, 780 if platform == "android" else None)
                        frames.append({"image": relative, "label": caption})
                    modes.append({"id": "ready" if index == 1 else f"state-{index}", "label": label, "frames": frames})
                data["items"].append({
                    "id": "compose-" + key, "title": title, "group": group, "type": "Рендер Compose",
                    "platform": platform, "source": "compose", "controls": [], "variants": modes,
                })


def board_fonts():
    ui = Path("C:/Windows/Fonts")
    if not (ui / "segoeui.ttf").is_file():
        ui = Path("/usr/share/fonts/truetype/dejavu")
    regular = ui / ("segoeui.ttf" if (ui / "segoeui.ttf").exists() else "DejaVuSans.ttf")
    semibold = ui / ("seguisb.ttf" if (ui / "seguisb.ttf").exists() else "DejaVuSans-Bold.ttf")
    return str(regular), str(semibold)


def overview(raw):
    board = Image.new("RGB", (1770, 1337), "#141b20")
    draw = ImageDraw.Draw(board)
    regular, semibold = board_fonts()
    draw.text((40, 23), "Световод", fill="#f3f5ff", font=ImageFont.truetype(str(semibold), 50))
    draw.text((42, 87), "LerNET 1.2.0  ·  Рабочая область", fill="#a9d8d0", font=ImageFont.truetype(str(regular), 24))
    draw.line((40, 129, 1730, 129), fill="#465357", width=1)

    def panel(name, x, y, width, label):
        draw.text((x, y), label, fill="#b9c9c4", font=ImageFont.truetype(str(semibold), 22))
        with Image.open(raw / (name + ".png")) as image:
            height = round(image.height * width / image.width)
            photo = image.convert("RGB").resize((width, height), Image.Resampling.LANCZOS)
            board.paste(photo, (x, y + 34))
            draw.rectangle((x, y + 34, x + width - 1, y + 33 + height), outline="#465357")

    panel("windows/profile/ready", 40, 151, 824, "Windows · VPN")
    panel("windows/expert/ready", 906, 151, 824, "Windows · Эксперт")
    panel("android/gestures/workspace-panes-1", 40, 747, 246, "Android · Пульт")
    panel("android/gestures/workspace-panes-2", 309, 747, 246, "Android · Библиотека")
    panel("android/gestures/workspace-panes-3", 578, 747, 246, "Android · Сведения")
    panel("windows/gestures/workspace-panes-3", 864, 747, 620, "Windows · Узкое окно")
    encode(board, CATALOG / "overview.webp")


def library_detail(raw, data):
    examples = {item["platform"]: item["variants"][0]["frames"] for item in data["items"] if item["id"] == "folder-symbols"}
    panels = []
    for platform, index, label in (("windows", 0, "Windows · Раскрыто"), ("windows", 1, "Windows · Закрыто"),
                                   ("android", 0, "Android · Библиотека")):
        frame = examples[platform][index]
        with Image.open(raw / Path(frame["image"]).relative_to("images").with_suffix(".png")) as image:
            photo = image.crop(frame["libraryBounds"]).convert("RGB")
            if platform == "android":
                photo = photo.resize((photo.width // 2, photo.height // 2), Image.Resampling.LANCZOS)
        panels.append((label, photo))
    margin, gap, top = 28, 19, 135
    width = 2 * margin + (len(panels) - 1) * gap + sum(photo.width for _, photo in panels)
    height = top + max(photo.height for _, photo in panels) + margin
    board = Image.new("RGB", (width, height), "#141b20")
    draw = ImageDraw.Draw(board)
    regular, semibold = board_fonts()
    draw.text((28, 17), "Папки и конфиги", fill="#f3f5ff", font=ImageFont.truetype(semibold, 38))
    draw.text((29, 68), "LerNET 1.2.0  ·  Световод", fill="#a9d8d0", font=ImageFont.truetype(regular, 18))
    draw.line((margin, 100, width - margin, 100), fill="#465357")
    caption = ImageFont.truetype(semibold, 17)
    x = margin
    for label, photo in panels:
        draw.text((x, 109), label, fill="#b9c9c4", font=caption)
        board.paste(photo, (x, top))
        draw.rectangle((x, top, x + photo.width - 1, top + photo.height - 1), outline="#465357")
        x += photo.width + gap
    encode(board, CATALOG / "library.webp", lossless=True)


def console_review(raw):
    """Keep the original CSS-pixel size of each instrument on both platforms."""
    board = Image.new("RGB", (1100, 1150), "#141c1f")
    draw = ImageDraw.Draw(board)
    regular, semibold = board_fonts()
    draw.text((28, 17), "Световод", fill="#edf1e9", font=ImageFont.truetype(semibold, 38))
    draw.text((30, 70), "LerNET 1.2.0  ·  Windows и Android", fill="#accec0", font=ImageFont.truetype(regular, 18))
    draw.line((28, 104, 1072, 104), fill="#44544f")
    examples = [
        ("windows/profile-actions/ready", "Сервисная кассета · Windows", (295, 180, 945, 662), (28, 127), 1),
        ("android/network/reportPath", "Страницы снимка · Android", (24, 418, 726, 1382), (703, 127), 2),
        ("windows/graph-layout/ready", "Монтажная плата · Windows", (295, 238, 945, 666), (28, 667), 1),
        ("android/conditions/compound", "Составное правило · Android", (24, 398, 726, 1072), (703, 667), 2),
    ]
    for name, caption, bounds, (x, y), scale in examples:
        draw.text((x, y), caption, fill="#c6d3c8", font=ImageFont.truetype(semibold, 17))
        with Image.open(raw / (name + ".png")) as screen:
            crop = screen.crop(bounds).convert("RGB")
            if scale != 1:
                crop = crop.resize((crop.width // scale, crop.height // scale), Image.Resampling.LANCZOS)
        board.paste(crop, (x, y + 27))
    encode(board, CATALOG / "console-review.webp", lossless=True)


def dock_comparison(raw):
    rows = ("Подключён конфиг", "Папка выбрала тот же выход", "Папка перешла на резерв")
    columns = []
    for platform, scale in (("windows", 1), ("android", 2)):
        captures = []
        for index in range(1, len(rows) + 1):
            with Image.open(raw / platform / "gestures" / f"source-display-{index}.png") as shot:
                captures.append(shot.convert("RGB").resize((shot.width // scale, shot.height // scale), Image.Resampling.LANCZOS))
        assert len({shot.size for shot in captures}) == 1
        columns.append(captures)
    margin, gap, top = 20, 20, 52
    row_height = max(column[0].height for column in columns) + 41
    width = 2 * margin + gap + sum(column[0].width for column in columns)
    board = Image.new("RGB", (width, top + row_height * len(rows)), "#141c1f")
    draw = ImageDraw.Draw(board)
    regular, semibold = board_fonts()
    heading, caption = ImageFont.truetype(semibold, 21), ImageFont.truetype(regular, 15)
    x = margin
    for platform, captures in zip(("Windows", "Android"), columns):
        draw.text((x, 13), platform, fill="#e1e9e3", font=heading)
        for index, shot in enumerate(captures):
            y = top + index * row_height
            draw.text((x, y), rows[index], fill="#b9c9bf", font=caption)
            board.paste(shot, (x, y + 24))
        x += captures[0].width + gap
    encode(board, CATALOG / "source-display.webp", lossless=True)


def frames(data):
    return [frame for item in data["items"] for state in item["variants"] for frame in state["frames"]]


def image_names(data):
    return [name for frame in frames(data) for name in (frame["image"], frame.get("animation", {}).get("image")) if name]


def remove_obsolete_images(data):
    manifest = CATALOG / "frames.js"
    if not manifest.exists():
        return
    before = json.loads(manifest.read_text(encoding="utf-8").removeprefix("const renderCatalog = ").strip().removesuffix(";"))
    image_root = (CATALOG / "images").resolve()
    for name in set(image_names(before)) - set(image_names(data)):
        file = (CATALOG / name).resolve()
        assert file.is_relative_to(image_root) and file.suffix == ".webp", name
        file.unlink(missing_ok=True)


def package(data, destination):
    files = [
        "index.html", "workspace.css", "light-guide.css", "front-panel.css", "instrument-controls.css", "console-pages.css", "map.js", "rule-conditions.js", "model.js", "screen-content.js",
        "screens-view.js", "library-view.js", "connection-view.js", "ipv4-dials.js", "patch-bay.js", "hardware-controls.js", "spring-control.js", "workspace.js", "lernet.png",
        "styles/catalog.js", "styles/hardware.js", "renders/index.html", "renders/catalog.css",
        "renders/catalog.js", "renders/frames.js", "renders/overview.webp", "renders/library.webp", "renders/console-review.webp", "renders/source-display.webp",
    ]
    images = image_names(data)
    assert len(set(images)) == len(images)
    files.extend("renders/" + image for image in images)
    destination.parent.mkdir(parents=True, exist_ok=True)
    temp = destination.with_suffix(".tmp")
    with ZipFile(temp, "w", ZIP_DEFLATED, compresslevel=5) as archive:
        archive.writestr("Открыть.txt", "Распакуйте архив и откройте renders/index.html.\n"
                         "Интерактивный прототип использует только файлы из архива.\n")
        for name in sorted(files):
            archive.write(ROOT / name, name)
    with ZipFile(temp) as archive:
        assert archive.testzip() is None
        assert len(archive.namelist()) == len(set(files)) + 1
        assert all(archive.getinfo(name).file_size == (ROOT / name).stat().st_size for name in files)
    temp.replace(destination)
    return len(images)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("raw", type=Path)
    parser.add_argument("android_zip", type=Path)
    parser.add_argument("bundle", type=Path)
    args = parser.parse_args()
    data = json.loads((args.raw / "manifest.json").read_text(encoding="utf-8"))
    assert data["http"] == 0
    for platform in ("windows", "android"):
        assert sum(item["platform"] == platform and item["type"] != "Действие" for item in data["items"]) == data["screens"]
    names = [frame["image"] for frame in frames(data)]
    assert len(names) == len(set(names)) == data["frameCount"]
    animations = [frame["animation"] for frame in frames(data) if "animation" in frame]
    with ThreadPoolExecutor(max_workers=4) as workers:
        list(workers.map(lambda name: copy_design_item(args.raw, name), names))
        list(workers.map(lambda animation: copy_animation(args.raw, animation), animations))
    add_native(data, args.android_zip)
    overview(args.raw)
    library_detail(args.raw, data)
    console_review(args.raw)
    dock_comparison(args.raw)
    remove_obsolete_images(data)
    (CATALOG / "frames.js").write_text("const renderCatalog = " + json.dumps(data, ensure_ascii=False) + ";\n", encoding="utf-8")
    package(data, args.bundle)
    all_frames = len(frames(data))
    print(json.dumps({"design": data["frameCount"], "compose": all_frames - data["frameCount"], "all": all_frames,"animations":len(animations),
                      "archiveBytes": args.bundle.stat().st_size}))


if __name__ == "__main__":
    main()
