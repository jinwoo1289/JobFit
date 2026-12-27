#!/usr/bin/env python3
"""합성 공고 10건 채점. 실제 공고가 아니므로 정답셋 31건과 합치지 않는다. LLM을 부르지 않는다.

사용법 (레포 루트에서):
    python eval/score_synthetic.py 8    # 프롬프트 버전

읽는 것: eval/synthetic/synthetic_ground_truth.json, eval/model-comparison/raw/synthetic-v<버전> (로컬 전용)
쓰는 것: eval/synthetic/results-v<버전>.md
"""
import json
import statistics as st
import sys
from collections import Counter
from pathlib import Path

import score as sc
from compare_models import load, table

HERE = Path(__file__).resolve().parent
VERSION = int(sys.argv[1])
RAW = HERE / "model-comparison" / "raw" / f"synthetic-v{VERSION}"
KNOWN = "SYN-09"  # "학습 가능" 문제를 이미 알고 있는 공고


def main():
    gt = json.loads((HERE / "synthetic" / "synthetic_ground_truth.json").read_text(encoding="utf-8"))
    ext = {}
    for line in (RAW / "ids.jsonl").read_text(encoding="utf-8").splitlines():
        row = json.loads(line)
        ext[row["id"]] = row["externalId"]
    aliases, concepts, certs = sc.load_vocab(HERE / "vocab.json")
    norm = sc.Normalizer(aliases, [s for g in gt for s in g["required"] + g["preferred"]])
    D = {(r, ext[i]): tries[-1] for (_, r, i), tries in load(RAW / "extraction").items()}
    rounds = [1, 2, 3]
    ids = [g["externalId"] for g in gt]
    bad = [(k, d["outcome"]) for k, d in D.items() if d["outcome"] != "SUCCESS"]
    if len(D) != len(ids) * len(rounds) or bad or {d["promptVersion"] for d in D.values()} != {VERSION}:
        raise SystemExit(f"채점하지 않음. 응답 {len(D)}건, 실패 {bad}")
    for g in gt:
        g["jobPostingId"] = g["externalId"]

    L = ["AI 초안 — 검토: 미완료", "", f"# 합성 공고 결과 (gpt-6-luna none, 프롬프트 v{VERSION})", "",
         "**실제 공고가 아니라 만든 공고 10건이다.** 정답셋 31건과 합치지 않고, 합격 판정에도 쓰지 않는다. 공고마다 3회.",
         "`eval/score_synthetic.py`가 만든 파일이라 직접 고치지 않는다.", ""]
    rows = []
    for title, skip in (("10건 전체", set()), (f"{KNOWN} 제외 9건", {KNOWN})):
        per = []
        for r in rounds:
            preds = {i: {"required": D[r, i]["required"], "preferred": D[r, i]["preferred"], "error": None} for i in ids if i not in skip}
            per.append(sc.summarize(sc.score([g for g in gt if g["externalId"] not in skip], preds, None, norm, concepts, certs)[0]))
        rows.append([title, *(f"{st.mean(s[k][j] for s in per):.3f}" for k in "mr" for j in (3, 4, 5)), f"{st.mean(s['p'][5] for s in per):.3f}",
                     " / ".join(f"{s['m'][5]:.3f}" for s in per), " / ".join(f"{s['r'][5]:.3f}" for s in per)])
    L += ["## 정확도 (3회 평균)", ""]
    L += table(["범위", "통합 P", "통합 R", "통합 F1", "필수 P", "필수 R", "필수 F1", "우대 F1", "회차별 통합 F1", "회차별 필수 F1"], rows)

    kinds = ["필수→우대", "우대→필수", "정답에 없음", "놓침", "필수·우대 중복"]
    total, detail = {k: Counter() for k in kinds}, []
    for g in gt:
        i = g["externalId"]
        tr = {norm.key(s) for s in g["required"]}
        tp = {norm.key(s) for s in g["preferred"]} - tr
        c = {k: Counter() for k in kinds}
        for r in rounds:
            req = {norm.key(s) for s in D[r, i]["required"]}
            pref = {norm.key(s) for s in D[r, i]["preferred"]}
            found = {"필수→우대": (pref - req) & tr, "우대→필수": req & tp, "정답에 없음": (req | pref) - tr - tp,
                     "놓침": (tr | tp) - req - pref, "필수·우대 중복": req & pref}
            for k, v in found.items():
                c[k].update(v)
                total[k][r] += len(v)
        detail.append([i + (" (이미 아는 문제)" if i == KNOWN else ""), *(", ".join(f"{norm.show(s)}×{n}" for s, n in sorted(c[k].items())) or "-" for k in kinds)])
    L += ["## 오류 건수", ""]
    L += table(["유형", "3회 합계", "회차별"], [[k, sum(v.values()), " / ".join(str(v[r]) for r in rounds)] for k, v in total.items()])
    L += ["## 공고별 틀린 기술", "", "숫자는 3회 중 나온 횟수.", ""] + table(["공고", *kinds], detail)
    (HERE / "synthetic" / f"results-v{VERSION}.md").write_text("\n".join(L), encoding="utf-8")
    print("\n".join(L))

    print("--- 응답 값")
    for i in ids:
        for r in rounds:
            m = json.loads(D[r, i]["response"]["choices"][0]["message"]["content"])
            print(i, r, json.dumps(m, ensure_ascii=False))
    print("평균 ms", round(st.mean(d["durationMs"] for d in D.values())), "비용", round(sum(d["costUsd"] for d in D.values()), 5))


if __name__ == "__main__":
    main()
