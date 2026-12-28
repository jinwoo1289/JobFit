#!/usr/bin/env python3
"""실제 공고 5건 채점. 정답셋 31건과 합치지 않는다. LLM을 부르지 않는다.

사용법 (레포 루트에서):
    python eval/score_real.py freeze   # 추출 전에 1회: 라벨·이름 맞춤의 해시를 남긴다
    python eval/score_real.py          # 채점. 해시가 다르면 채점하지 않는다

읽는 것: eval/real/real_ground_truth.json, eval/real/name_mapping.json, eval/vocab.json, eval/model-comparison/raw/real-v7 (로컬 전용)
쓰는 것: eval/real/frozen.json, eval/real/results-v7.md
"""
import hashlib
import json
import statistics as st
import sys
from collections import Counter
from datetime import datetime
from pathlib import Path

import score as sc
from compare_models import load, table

HERE = Path(__file__).resolve().parent
REAL = HERE / "real"
RAW = HERE / "model-comparison" / "raw" / "real-v7"
VERSION = 7
ROUNDS = [1, 2, 3]
KINDS = ["필수→우대", "우대→필수", "정답에 없음", "놓침"]
FROZEN = [REAL / "real_ground_truth.json", REAL / "name_mapping.json", HERE / "vocab.json"]


def hashes():
    # 줄바꿈 변환(CRLF)에는 영향받지 않게 한다.
    return {f.name: hashlib.sha256(f.read_bytes().replace(b"\r\n", b"\n")).hexdigest() for f in FROZEN}


def normalizer(g, aliases, mapping):
    """공고 하나의 이름 맞춤. equivalents는 그 공고에만 적용한다."""
    a = dict(aliases)
    a |= {sc.strict_key(p + s): "AWS" for s in mapping["AWS"] for p in mapping["prefixes"]}
    a |= {sc.strict_key(e): name for name, es in g["equivalents"].items() for e in es}
    return sc.Normalizer(a, g["required"] + g["preferred"])


def freeze():
    if (REAL / "frozen.json").exists() or RAW.exists():
        raise SystemExit("이미 고정했거나 추출 결과가 있음")
    data = {"frozenAt": datetime.now().astimezone().isoformat(timespec="seconds"), "sha256": hashes()}
    (REAL / "frozen.json").write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    print(data)


def main():
    frozen = json.loads((REAL / "frozen.json").read_text(encoding="utf-8"))
    if frozen["sha256"] != hashes():
        raise SystemExit("채점하지 않음. 라벨이나 이름 맞춤이 고정한 뒤 바뀜")
    gt = json.loads((REAL / "real_ground_truth.json").read_text(encoding="utf-8"))
    mapping = json.loads((REAL / "name_mapping.json").read_text(encoding="utf-8"))
    aliases, concepts, certs = sc.load_vocab(HERE / "vocab.json")
    ext = {r["id"]: r["externalId"] for r in map(json.loads, (RAW / "ids.jsonl").read_text(encoding="utf-8").splitlines())}
    calls = load(RAW / "extraction")
    D = {(r, ext[i]): tries[-1] for (_, r, i), tries in calls.items()}
    ids = [g["externalId"] for g in gt]
    bad = [(k, d["outcome"]) for k, d in D.items() if d["outcome"] != "SUCCESS"]
    if set(D) != {(r, i) for r in ROUNDS for i in ids} or bad or {(d["condition"], d["promptVersion"]) for d in D.values()} != {("luna-none", VERSION)}:
        raise SystemExit(f"채점하지 않음. 응답 {len(D)}건, 실패 {bad}")
    if min(d["runAt"] for d in D.values()) <= frozen["frozenAt"]:
        raise SystemExit("채점하지 않음. 고정하기 전에 추출한 결과가 있음")
    norms = {g["externalId"]: normalizer(g, aliases, mapping) for g in gt}
    for g in gt:
        g["jobPostingId"] = g["externalId"]

    rows = {(r, g["externalId"]): sc.score([g], {g["externalId"]: {**D[r, g["externalId"]], "error": None}}, None,
                                           norms[g["externalId"]], concepts, certs)[0][0] for r in ROUNDS for g in gt}
    f3 = lambda x: f"{x:.3f}"
    L = ["AI 초안 — 검토: 미완료", "", "# 실제 공고 5건 결과 (gpt-6-luna none, 프롬프트 v7)", "",
         "정답셋 31건과 합치지 않는다. 공고마다 3회. `eval/score_real.py`가 만든 파일이라 직접 고치지 않는다.", "",
         f"라벨과 이름 맞춤은 추출 전({frozen['frozenAt']})에 고정했다.", "", "## 정확도 (공고 5건 합산)", ""]
    out = []
    per = [sc.summarize([rows[r, i] for i in ids]) for r in ROUNDS]
    for r, s in zip(ROUNDS, per):
        out.append([r, *map(f3, s["r"][3:]), "/".join(map(str, s["r"][:3])), *map(f3, s["m"][3:]), "/".join(map(str, s["m"][:3])), f3(s["p"][5])])
    avg = lambda k, j: f"**{st.mean(s[k][j] for s in per):.3f}**"
    out.append(["**평균**", *(avg("r", j) for j in (3, 4, 5)), "", *(avg("m", j) for j in (3, 4, 5)), "", avg("p", 5)])
    L += table(["회차", "필수 P", "필수 R", "필수 F1", "필수 TP/FP/FN", "전체 P", "전체 R", "전체 F1", "전체 TP/FP/FN", "우대 F1"], out)

    total, detail, f1 = {k: Counter() for k in KINDS}, [], []
    for g in gt:
        i, n = g["externalId"], norms[g["externalId"]]
        tr = {n.key(s) for s in g["required"]}
        tp = {n.key(s) for s in g["preferred"]} - tr
        c = {k: Counter() for k in KINDS}
        for r in ROUNDS:
            req = {n.key(s) for s in D[r, i]["required"]}
            pref = {n.key(s) for s in D[r, i]["preferred"]} - req
            for k, v in zip(KINDS, (pref & tr, req & tp, (req | pref) - tr - tp, (tr | tp) - req - pref)):
                c[k].update(v)
                total[k][r] += len(v)
        name = f"{i} {g['company']}"
        detail.append([name, *(", ".join(f"{n.show(s)}×{x}" for s, x in sorted(c[k].items())) or "-" for k in KINDS)])
        # 정답도 예측도 필수가 비어 있으면 F1을 정할 수 없다.
        req_f1 = [f3(rows[r, i]["r_tp"] * 2 / d) if (d := 2 * rows[r, i]["r_tp"] + rows[r, i]["r_fp"] + rows[r, i]["r_fn"]) else "해당 없음" for r in ROUNDS]
        all_f1 = [f3(sc.prf(rows[r, i]["m_tp"], rows[r, i]["m_fp"], rows[r, i]["m_fn"])[2]) for r in ROUNDS]
        f1.append([name, " / ".join(req_f1), " / ".join(all_f1)])
    L += ["## 오류 건수", ""] + table(["유형", "3회 합계", "회차별"], [[k, sum(v.values()), " / ".join(str(v[r]) for r in ROUNDS)] for k, v in total.items()])
    L += ["## 공고별 F1", ""] + table(["공고", "필수 F1 (1/2/3회)", "전체 F1 (1/2/3회)"], f1)
    L += ["## 공고별 틀린 기술", "", "숫자는 3회 중 나온 횟수.", ""] + table(["공고", *KINDS], detail)
    (REAL / "results-v7.md").write_text("\n".join(L), encoding="utf-8")
    print("\n".join(L))

    print("--- 응답 값")
    for i in ids:
        for r in ROUNDS:
            d = D[r, i]
            print(i, r, json.dumps({"필수": d["required"], "우대": d["preferred"], "후처리 전": d["raw"]}, ensure_ascii=False))
    print("호출", sum(map(len, calls.values())), "비용", round(sum(d["costUsd"] for v in calls.values() for d in v), 5),
          "평균 ms", round(st.mean(d["durationMs"] for d in D.values())))


if __name__ == "__main__":
    freeze() if sys.argv[1:] == ["freeze"] else main()
