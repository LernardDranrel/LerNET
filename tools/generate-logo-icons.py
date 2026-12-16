"""Export the marks rendered by the desktop client, without overwriting its source logo."""

from pathlib import Path
import os
import subprocess


ROOT = Path(__file__).resolve().parents[1]
DESTINATION = ROOT / "desktop-app" / "build" / "tray-icons"


def main() -> None:
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    subprocess.run(
        [str(wrapper), ":desktop-app:test", "--rerun", "--tests", "app.lernet.desktop.TrayRenderTest"],
        cwd=ROOT, check=True, env={**os.environ, "LERNET_EXPORT_TRAY": "1"},
    )
    for status in ("", "-pending", "-running", "-failed"):
        file = DESTINATION / f"lernet-icon{status}.png"
        if not file.is_file():
            raise SystemExit(f"Missing desktop artwork at {file}")
        print(file)


if __name__ == "__main__":
    main()
