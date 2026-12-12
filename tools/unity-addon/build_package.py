"""
Unity アドオン ConvertVRCAtoKeshin（converter/Keshin.Unity）を .unitypackage にする。

1. Keshin.Format を Release で組み立て、DLL をアドオンの Editor/Plugins/ に入れる（DLL は git に入れない）
2. アドオンのフォルダの中身を、Assets/ConvertVRCAtoKeshin/ に入る .unitypackage にする。package.json は入れない（版の番号を読むためだけに置いている）

.meta の GUID はリポジトリのものをそのまま使う。いちばん上のフォルダだけは .meta が無いので、GUID をここで決めている。
出力は build/unity-addon/ConvertVRCAtoKeshin-<版>.unitypackage。確かめるときは Unity を -importPackage <ファイル> で起動して入れる。
"""
import argparse
import gzip
import hashlib
import io
import json
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ADDON = ROOT / "converter" / "Keshin.Unity"
FORMAT = ROOT / "converter" / "Keshin.Format"
OUT = ROOT / "build" / "unity-addon"
INSTALL_PATH = "Assets/ConvertVRCAtoKeshin"
# Assets/ConvertVRCAtoKeshin の GUID。変えると、入れ直したときに別のフォルダとして扱われるので変えない
ROOT_GUID = "9e328f75f1144018aeb3cf5f4094cc05"
EXCLUDED = {"package.json"}
FOLDER_META = "fileFormatVersion: 2\nguid: {guid}\nfolderAsset: yes\nDefaultImporter:\n  externalObjects: {{}}\n  userData: \n  assetBundleName: \n  assetBundleVariant: \n"
# 時刻を固定して、同じ中身なら同じファイルにする（2026-01-01 00:00:00 UTC）
FIXED_TIME = 1767225600


def build_dll() -> None:
    subprocess.run(["dotnet", "build", str(FORMAT / "Keshin.Format.csproj"), "-c", "Release", "-nologo", "-v", "q"], check=True)
    dll = FORMAT / "bin" / "Release" / "netstandard2.1" / "Keshin.Format.dll"
    shutil.copyfile(dll, ADDON / "Editor" / "Plugins" / "Keshin.Format.dll")


def guid_of(meta: Path) -> str:
    for line in meta.read_text(encoding="utf-8").splitlines():
        if line.startswith("guid: "):
            return line[len("guid: "):].strip()
    raise SystemExit(f"{meta} に guid がありません")


def entries() -> list[tuple[str, str, bytes | None, bytes]]:
    """(GUID, Unity のプロジェクトでの場所, 中身（フォルダは None）, .meta の中身)"""
    result = [(ROOT_GUID, INSTALL_PATH, None, FOLDER_META.format(guid=ROOT_GUID).encode("utf-8"))]
    for p in sorted(ADDON.rglob("*")):
        relative = p.relative_to(ADDON).as_posix()
        if p.suffix == ".meta" or relative in EXCLUDED:
            continue
        meta = p.with_name(p.name + ".meta")
        if not meta.is_file():
            raise SystemExit(f"{relative} に .meta がありません")
        result.append((guid_of(meta), f"{INSTALL_PATH}/{relative}", None if p.is_dir() else p.read_bytes(), meta.read_bytes()))
    guids = [e[0] for e in result]
    if len(set(guids)) != len(guids):
        raise SystemExit("同じ GUID の .meta が 2 つあります")
    return result


def add(tar: tarfile.TarFile, name: str, data: bytes | None) -> None:
    info = tarfile.TarInfo(name)
    info.mtime = FIXED_TIME
    info.uid = info.gid = 0
    info.uname = info.gname = ""
    if data is None:
        info.type = tarfile.DIRTYPE
        info.mode = 0o755
        tar.addfile(info)
    else:
        info.size = len(data)
        info.mode = 0o644
        tar.addfile(info, io.BytesIO(data))


def write_unitypackage(path: Path, items: list[tuple[str, str, bytes | None, bytes]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("wb") as f, gzip.GzipFile(filename="", mode="wb", fileobj=f, mtime=0) as gz, tarfile.open(fileobj=gz, mode="w", format=tarfile.USTAR_FORMAT) as tar:
        for guid, pathname, asset, meta in sorted(items, key=lambda e: e[0]):
            add(tar, guid, None)
            if asset is not None:
                add(tar, f"{guid}/asset", asset)
            add(tar, f"{guid}/asset.meta", meta)
            add(tar, f"{guid}/pathname", pathname.encode("utf-8"))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.parse_args()

    build_dll()
    manifest = json.loads((ADDON / "package.json").read_text(encoding="utf-8"))
    items = entries()
    path = OUT / f"{manifest['displayName']}-{manifest['version']}.unitypackage"
    write_unitypackage(path, items)
    print(f"unitypackage: {path}（{len(items)} 件）")
    print(f"sha256: {hashlib.sha256(path.read_bytes()).hexdigest()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
