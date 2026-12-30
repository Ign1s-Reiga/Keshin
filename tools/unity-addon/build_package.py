"""
Unity アドオン ConvertVRCAtoKeshin（converter/Keshin.Unity）を .unitypackage にする。

1. Keshin.Format を Release で組み立て、DLL をアドオンの Editor/Plugins/ に入れる（DLL は git に入れない）
2. アドオンのフォルダの中身を、Assets/ConvertVRCAtoKeshin/ に入る .unitypackage にする。package.json は入れない（版の番号を読むためだけに置いている）

.meta の GUID はリポジトリのものをそのまま使う。いちばん上のフォルダだけは .meta が無いので、GUID をここで決めている。
ファイルの時刻はリポジトリのファイルの時刻をそのまま入れる。Unity は読み込んだファイルにこの時刻を付け、時刻が前と同じファイルは変わっていないと見なして
読み込み直さない（コンパイルもし直さない）ので、時刻は固定しない。
出力は build/unity-addon/ConvertVRCAtoKeshin-<版>.unitypackage。版は package.json のものか、--version で渡したもの（リリースではタグの版を渡す）。
確かめるときは Unity を -importPackage <ファイル> で起動して入れる。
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
from dataclasses import dataclass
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


@dataclass
class Item:
    guid: str
    pathname: str
    asset: bytes | None  # フォルダは None
    meta: bytes
    asset_time: int
    meta_time: int


def build_dll() -> None:
    subprocess.run(["dotnet", "build", str(FORMAT / "Keshin.Format.csproj"), "-c", "Release", "-nologo", "-v", "q"], check=True)
    dll = FORMAT / "bin" / "Release" / "netstandard2.1" / "Keshin.Format.dll"
    # 時刻も写す（組み立て直さなければ時刻は変わらない）
    shutil.copy2(dll, ADDON / "Editor" / "Plugins" / "Keshin.Format.dll")


def guid_of(meta: Path) -> str:
    for line in meta.read_text(encoding="utf-8").splitlines():
        if line.startswith("guid: "):
            return line[len("guid: "):].strip()
    raise SystemExit(f"{meta} に guid がありません")


def mtime(p: Path) -> int:
    return int(p.stat().st_mtime)


def entries() -> list[Item]:
    result = []
    for p in sorted(ADDON.rglob("*")):
        relative = p.relative_to(ADDON).as_posix()
        if p.suffix == ".meta" or relative in EXCLUDED:
            continue
        meta = p.with_name(p.name + ".meta")
        if not meta.is_file():
            raise SystemExit(f"{relative} に .meta がありません")
        folder = p.is_dir()
        result.append(Item(guid_of(meta), f"{INSTALL_PATH}/{relative}", None if folder else p.read_bytes(), meta.read_bytes(), mtime(meta if folder else p), mtime(meta)))
    # いちばん上のフォルダには、中のいちばん新しい時刻を付ける
    newest = max(max(i.asset_time, i.meta_time) for i in result)
    result.insert(0, Item(ROOT_GUID, INSTALL_PATH, None, FOLDER_META.format(guid=ROOT_GUID).encode("utf-8"), newest, newest))
    guids = [i.guid for i in result]
    if len(set(guids)) != len(guids):
        raise SystemExit("同じ GUID の .meta が 2 つあります")
    return result


def add(tar: tarfile.TarFile, name: str, data: bytes | None, time: int) -> None:
    info = tarfile.TarInfo(name)
    info.mtime = time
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


def write_unitypackage(path: Path, items: list[Item]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("wb") as f, gzip.GzipFile(filename="", mode="wb", fileobj=f, mtime=0) as gz, tarfile.open(fileobj=gz, mode="w", format=tarfile.USTAR_FORMAT) as tar:
        for i in sorted(items, key=lambda e: e.guid):
            add(tar, i.guid, None, i.asset_time)
            if i.asset is not None:
                add(tar, f"{i.guid}/asset", i.asset, i.asset_time)
            add(tar, f"{i.guid}/asset.meta", i.meta, i.meta_time)
            add(tar, f"{i.guid}/pathname", i.pathname.encode("utf-8"), i.asset_time)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--version", help="ファイルの名前に付ける版（省くと package.json の版）")
    args = parser.parse_args()

    build_dll()
    manifest = json.loads((ADDON / "package.json").read_text(encoding="utf-8"))
    items = entries()
    path = OUT / f"{manifest['displayName']}-{args.version or manifest['version']}.unitypackage"
    write_unitypackage(path, items)
    print(f"unitypackage: {path}（{len(items)} 件）")
    print(f"sha256: {hashlib.sha256(path.read_bytes()).hexdigest()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
