"""
Keshin の Unity アドオン（converter/Keshin.Unity）を VCC のパッケージにする。

1. Keshin.Format を Release で組み立て、DLL をパッケージの Editor/Plugins/ に入れる（DLL は git に入れない）
2. パッケージのフォルダの中身を zip にする（package.json が zip のいちばん上に来る形。VRChat のテンプレートと同じ）
3. --base-url を渡したときだけ、VPM の一覧（index.json）も書く
4. --install <Unity のプロジェクト> を渡すと、そのプロジェクトの Packages/ にパッケージのフォルダを写す（確かめる用）

出力は build/vpm/。
"""
import argparse
import hashlib
import json
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = ROOT / "converter" / "Keshin.Unity"
FORMAT = ROOT / "converter" / "Keshin.Format"
OUT = ROOT / "build" / "vpm"


def build_dll() -> None:
    subprocess.run(["dotnet", "build", str(FORMAT / "Keshin.Format.csproj"), "-c", "Release", "-nologo", "-v", "q"], check=True)
    dll = FORMAT / "bin" / "Release" / "netstandard2.1" / "Keshin.Format.dll"
    shutil.copyfile(dll, PACKAGE / "Editor" / "Plugins" / "Keshin.Format.dll")


def package_files() -> list[Path]:
    return sorted(p for p in PACKAGE.rglob("*") if p.is_file())


def make_zip(manifest: dict) -> Path:
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / f"{manifest['name']}-{manifest['version']}.zip"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for f in package_files():
            # 時刻を固定して、同じ中身なら同じ zip にする
            info = zipfile.ZipInfo(f.relative_to(PACKAGE).as_posix(), date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, f.read_bytes())
    return path


def write_listing(manifest: dict, zip_path: Path, base_url: str) -> Path:
    base = base_url.rstrip("/")
    version = dict(manifest)
    version["url"] = f"{base}/{zip_path.name}"
    version["zipSHA256"] = hashlib.sha256(zip_path.read_bytes()).hexdigest()
    listing = {
        "name": "Keshin",
        "id": "net.reiga7953.vpm",
        "url": f"{base}/index.json",
        "author": manifest["author"]["name"],
        "packages": {manifest["name"]: {"versions": {manifest["version"]: version}}},
    }
    path = OUT / "index.json"
    path.write_text(json.dumps(listing, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return path


def install(project: Path, manifest: dict) -> Path:
    target = project / "Packages" / manifest["name"]
    if target.exists():
        shutil.rmtree(target)
    shutil.copytree(PACKAGE, target)
    return target


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base-url", help="zip と index.json を置く場所の URL。渡したときだけ index.json を書く")
    parser.add_argument("--install", type=Path, help="パッケージを写す Unity のプロジェクトのフォルダ")
    args = parser.parse_args()

    build_dll()
    manifest = json.loads((PACKAGE / "package.json").read_text(encoding="utf-8"))
    zip_path = make_zip(manifest)
    print(f"zip: {zip_path}")
    print(f"sha256: {hashlib.sha256(zip_path.read_bytes()).hexdigest()}")
    if args.base_url:
        print(f"listing: {write_listing(manifest, zip_path, args.base_url)}")
    if args.install:
        print(f"installed: {install(args.install, manifest)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
