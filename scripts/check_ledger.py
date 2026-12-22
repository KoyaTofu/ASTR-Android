#!/usr/bin/env python3
"""台帳、機能一覧、コア部品一覧、シート、コードの対応の漏れを見つける。

使い方：python3 scripts/check_ledger.py
漏れがあれば 1 行ずつ出して、終了コード 1 で終わる。標準ライブラリだけで動く。
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DESIGN = ROOT / "docs/design"
SPECS = ROOT / "docs/specs"
MAIN = ROOT / "app/src/main/kotlin/io/github/koyatofu/astr"
REMOTES = {
    "ユーザーリモコン": "UserRemote.kt",
    "AI リモコン": "AiRemote.kt",
    "イベントリモコン": "EventRemote.kt",
}
# アプリの外に出る相手と、それを使うコードの目印
OUTSIDE = {
    "Anthropic の API": r"import okhttp3\.",
    "データベース": r"import androidx\.room\.(Dao|Database|Room)\b",
    "DataStore": r"import androidx\.datastore\.",
    "Android Keystore": r"import java\.security\.KeyStore\b",
    "アプリ専用のファイル": r"import java\.io\.File\b|import android\.util\.AtomicFile\b",
    "Android のアラーム": r"import android\.app\.AlarmManager\b",
    "Android の通知": r"import (android\.app\.NotificationManager|androidx\.core\.app\.NotificationManagerCompat)\b",
    "Android の音声認識": r"import android\.speech\.SpeechRecognizer\b",
    "Android の読み上げ": r"import android\.speech\.tts\.TextToSpeech\b",
    "Android の設定の画面": r"import android\.provider\.Settings\b",
    "クリップボード": r"import android\.content\.ClipboardManager\b",
    "ブラウザ": r"import androidx\.compose\.ui\.platform\.LocalUriHandler\b",
    "マイク": r"import android\.media\.AudioRecord\b",
    "スピーカーとバイブ": r"import android\.media\.MediaPlayer\b|import android\.os\.Vibrator\b",
    "Android の接続の知らせ": r"import android\.net\.ConnectivityManager\b",
}

errors: list[str] = []


def error(message: str) -> None:
    errors.append(message)


def rows(text: str, first: str) -> list[list[str]]:
    """最初の列が [first] の正規表現に合う、表の行を返す。"""
    found = []
    for line in text.splitlines():
        if line.startswith("|"):
            cells = [c.strip() for c in line.strip().strip("|").split(" | ")]
            if re.fullmatch(first, cells[0]):
                found.append(cells)
    return found


def numbers(cell: str, prefix: str) -> set[str]:
    """[prefix]（F-、UC、C）で始まる番号を全部返す。UC6 のような、分野だけの書き方は数えない。"""
    shape = r"\d{3}" if prefix == "F-" else r"\d+-\d+"
    return set(re.findall(rf"(?<![A-Za-z0-9-]){prefix}{shape}(?![0-9])", cell))


def table(path: Path, first: str) -> dict[str, list[str]]:
    result: dict[str, list[str]] = {}
    for cells in rows(path.read_text(encoding="utf-8"), first):
        if cells[0] in result:
            error(f"{path.name}: {cells[0]} が 2 回出てくる")
        result[cells[0]] = cells
    return result


def check_ledger(usecases, features, cores):
    """台帳と、3 つの一覧を突き合わせる。使われている UC の集合を機能ごとに返す。"""
    text = (DESIGN / "ledger.md").read_text(encoding="utf-8")
    main, _, reasons = text.partition("## 3. ")
    ledger: dict[str, list[str]] = {}
    for cells in rows(main, r"UC\d+-\d+"):
        if cells[0] in ledger:
            error(f"台帳: {cells[0]} の行が 2 つある")
        ledger[cells[0]] = cells
    explained = {n for cells in rows(reasons, r"UC.*") for n in numbers(cells[0], "UC")}
    used_by: dict[str, set[str]] = {f: set() for f in features}
    used_cores: set[str] = set()
    for uc in usecases.keys() - ledger.keys():
        error(f"台帳: {uc} の行がない")
    for uc, (_, name, feature_cell, core_cell) in ledger.items():
        if uc not in usecases:
            error(f"台帳: {uc} はユースケース一覧にない")
            continue
        if name != usecases[uc][1]:
            error(f"台帳: {uc} の名前がユースケース一覧と違う")
        prototype = usecases[uc][3] == "試作"
        for label, cell in (("機能", feature_cell), ("コア部品", core_cell)):
            if not cell:
                error(f"台帳: {uc} の{label}が空")
            if prototype and "未着手" in cell:
                error(f"台帳: 試作の {uc} の{label}が未着手")
        for f in numbers(feature_cell, "F-"):
            if f in features:
                used_by[f].add(uc)
            else:
                error(f"台帳: {uc} の {f} が機能一覧にない")
        for c in numbers(core_cell, "C"):
            if c not in cores:
                error(f"台帳: {uc} の {c} がコア部品一覧にない")
            elif prototype and not cores[c][3].startswith("試作"):
                error(f"台帳: 試作の {uc} が、時期が「後」の {c} を使っている")
        if "未着手" not in core_cell:
            used_cores |= numbers(core_cell, "C")
        if (feature_cell == "なし") != (uc in explained):
            error(f"台帳: {uc} の「機能がない理由」と、機能の列が合わない")
    for f, users in used_by.items():
        if not users:
            error(f"台帳: {f} がどのユースケースにも使われていない")
    for c, cells in cores.items():
        if cells[3].startswith("試作") and c not in used_cores:
            error(f"台帳: 試作の {c} がどのユースケースにも使われていない")
    return used_by


def check_outside(title: str, body: str) -> None:
    """図の「アプリの外」の枠と、「外に出る所」の表が合っているかを見る。"""
    drawn = set()
    for box in re.findall(r"box [^\n]*アプリの外\n(.*?)\n\s*end\n", body, re.S):
        for name in re.findall(r"participant \S+ as (.+)", box):
            drawn.add(name.split("<br/>")[0].split("（")[0].strip())
    listed = set()
    if "外に出る所：\n" in body:
        part = body.split("外に出る所：\n", 1)[1].split("\n#### ", 1)[0]
        first_table = part.strip().split("\n\n")[0]
        for line in first_table.splitlines()[2:]:
            listed.add(line.strip("| ").split(" | ")[0].split("（")[0].strip())
    elif "外に出る所：なし" not in body:
        error(f"{title}: 「外に出る所」が書かれていない")
    for name in sorted((drawn | listed) - OUTSIDE.keys()):
        error(f"{title}: 外の相手「{name}」が、決まった呼び名にない")
    for name in sorted(drawn ^ listed):
        where = "表" if name in drawn else "図"
        error(f"{title}: 外の相手「{name}」が{where}にない")


def check_sheets(features, used_by, usecases, cores):
    """シートの番号、名前、ユースケースが、一覧と台帳に合っているかを見る。シートのボタンを返す。"""
    buttons: dict[str, dict[str, str]] = {name: {} for name in REMOTES}
    sheets = {}
    for path in sorted(SPECS.glob("*.md")):
        text = path.read_text(encoding="utf-8")
        for prefix, known in (("F-", features), ("UC", usecases), ("C", cores)):
            for n in sorted(numbers(text, prefix) - known.keys()):
                error(f"{path.name}: {n} が一覧にない")
        for part in re.split(r"^### (?=F-\d{3} )", text, flags=re.M)[1:]:
            head, _, body = part.partition("\n")
            body = re.split(r"^#{1,3} ", body, flags=re.M)[0]
            match = re.fullmatch(r"(F-\d{3}) (.+)（(UC[^（）]+)）", head)
            if not match:
                error(f"{path.name}: 見出し「{head}」の形が違う")
                continue
            f, name, ucs = match.groups()
            if f in sheets:
                error(f"{path.name}: {f} のシートが 2 つある")
            sheets[f] = path.name
            if f in features:
                if features[f][1] != name:
                    error(f"{path.name}: {f} の名前が機能一覧と違う")
                if numbers(ucs, "UC") != used_by[f]:
                    error(f"{path.name}: {f} のユースケースが台帳と違う")
            for cells in rows(body, "|".join(REMOTES)):
                button = re.match(r"`(\w+)`", cells[1])
                if button:
                    if button[1] in buttons[cells[0]]:
                        error(f"{path.name}: {cells[0]}の {button[1]} が、2 つの機能の入口にある")
                    buttons[cells[0]][button[1]] = f
            check_outside(f"{path.name} の {f}", body)
    for f, cells in features.items():
        link = re.search(r"\(\.\./specs/([\w-]+\.md)\)", cells[3])
        if link and sheets.get(f) != link[1]:
            error(f"機能一覧: {f} のシートが {link[1]} にない")
        if not link and cells[4] == "作成済み":
            error(f"機能一覧: {f} は作成済みなのに、シートがない")
        if not link and f in sheets:
            error(f"機能一覧: {f} は「{cells[3]}」だが、シートが {sheets[f]} にある")
    return buttons


def check_code(features, buttons, cores_text: str) -> None:
    """リモコンのボタンとシート、外に出るコードとコア部品一覧を、両方向で突き合わせる。"""
    for remote, file in REMOTES.items():
        path = MAIN / "remote" / file
        code = path.read_text(encoding="utf-8") if path.exists() else ""
        in_code = set(re.findall(r"^    suspend fun (\w+)\(", code, re.M))
        for name in sorted(in_code - buttons[remote].keys()):
            error(f"{file}: {name} がどのシートの入口にもない")
        for name, f in buttons[remote].items():
            done = features.get(f, [""] * 5)[4] == "作成済み"
            if done and name not in in_code:
                error(f"{file}: {f} のボタン {name} がない")
            if not done and name in in_code:
                error(f"機能一覧: {f} のボタン {name} がコードにあるのに、作成済みでない")
    listed = {c[0]: set(re.findall(r"`(\w+)`", c[1])) for c in rows(cores_text, "|".join(OUTSIDE))}
    section = cores_text.partition("## 外に出る所")[2]
    for cells in rows(section, r".+"):
        if cells[0] not in OUTSIDE and cells[0] not in ("相手", "---"):
            error(f"コア部品一覧: 外の相手「{cells[0]}」が、決まった呼び名にない")
    for name, pattern in OUTSIDE.items():
        files = {p.stem for p in MAIN.rglob("*.kt") if re.search(pattern, p.read_text(encoding="utf-8"))}
        for extra in sorted(files - listed.get(name, set())):
            error(f"コア部品一覧: {extra} が「{name}」に出るのに、書かれていない")
        for missing in sorted(listed.get(name, set()) - files):
            error(f"コア部品一覧: {missing} は「{name}」に出ると書かれているのに、出ていない")


def main() -> int:
    usecases = table(DESIGN / "usecases.md", r"UC\d+-\d+")
    features = table(DESIGN / "features.md", r"F-\d{3}")
    cores = table(DESIGN / "core-parts.md", r"C\d+-\d+")
    used_by = check_ledger(usecases, features, cores)
    buttons = check_sheets(features, used_by, usecases, cores)
    check_code(features, buttons, (DESIGN / "core-parts.md").read_text(encoding="utf-8"))
    for message in errors:
        print(message)
    print(f"ユースケース {len(usecases)}、機能 {len(features)}、コア部品 {len(cores)}、漏れ {len(errors)}")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
