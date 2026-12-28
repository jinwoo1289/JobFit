#!/usr/bin/env python3
"""새 프롬프트(luna none)를 직전 버전(luna none), gpt-4o v6와 비교. LLM을 부르지 않는다. 합격 기준은 eval/model-comparison/README.md 참고.

사용법 (레포 루트에서):
    python eval/compare_prompts.py 7    # v6와 비교
    python eval/compare_prompts.py 8    # v7과 비교

읽는 것: eval/model-comparison/raw/main(v6), eval/model-comparison/raw/v<버전> (로컬 전용)
쓰는 것: eval/model-comparison/results-v<버전>.md, eval/model-comparison/predictions/luna-none-v<버전>-r<N>.json
"""
import json
import statistics as st
import sys
from collections import Counter
from pathlib import Path

import score as sc
from compare_models import MARGIN, OUT, load, pct, table

HERE = Path(__file__).resolve().parent
RAW = OUT / "raw"
VERSION = int(sys.argv[1])
RUNS = {"gpt-4o v6": (RAW / "main", "gpt-4o"),
        **{f"luna none v{v}": (RAW / ("main" if v == 6 else f"v{v}"), "luna-none") for v in (VERSION - 1, VERSION)}}
BASE, OLD, NEW = RUNS
# v6 예시에 문장이 들어 있던 공고 (check_prompt_overlap.py로 확인)
LEAKED = {2, 3, 4, 5, 9, 12, 16, 17, 19, 21, 44, 45, 46, 83}
OTHER_FIELDS = ["minYears", "maxYears", "newGraduateAllowed", "requiredCertificates", "preferredCertificates", "jobCategory"]


def main():
    gt = json.loads((HERE / "ground_truth.json").read_text(encoding="utf-8"))
    company = {g["jobPostingId"]: g["company"] for g in gt}
    G = {g["jobPostingId"]: g for g in gt}
    aliases, concepts, certs = sc.load_vocab(HERE / "vocab.json")
    norm = sc.Normalizer(aliases, [s for g in gt for s in g["required"] + g["preferred"]])
    rounds = [1, 2, 3]
    D, judge = {}, {}
    for name, (root, cond) in RUNS.items():
        for (c, r, i), tries in load(root / "extraction").items():
            if c == cond:
                D[name, r, i] = tries[-1]
        for j in json.loads((root / "judge.json").read_text(encoding="utf-8")):
            if j["condition"] == cond:
                judge[name, j["round"], j["jobPostingId"]] = j
    absent = [(n, r, i) for n in RUNS for r in rounds for i in G if (n, r, i) not in D]
    infra = [k for k, d in D.items() if d["outcome"].startswith("INFRA_")]
    if absent or infra:
        raise SystemExit(f"채점하지 않음. 빠진 호출 {absent}, 재실행도 인프라 오류 {infra}")
    if {d.get("promptVersion") for (n, _, _), d in D.items() if n == NEW} != {VERSION}:
        raise SystemExit(f"raw/v{VERSION}의 프롬프트 버전이 {VERSION}이 아님")

    def skills(d):
        ok = d["outcome"] == "SUCCESS"
        return {"required": d["required"] if ok else [], "preferred": d["preferred"] if ok else [], "error": None if ok else d["outcome"]}

    def keys(n, r, i):
        s = skills(D[n, r, i])
        req = {norm.key(x) for x in s["required"]}
        return req, {norm.key(x) for x in s["preferred"]}

    truth = {}
    for i, g in G.items():
        req = {norm.key(s) for s in g["required"]}
        truth[i] = req, {norm.key(s) for s in g["preferred"]} - req

    for r in rounds:
        items = [{"jobPostingId": i, **{k: v for k, v in skills(D[NEW, r, i]).items() if v is not None},
                  **({"requiredAnyOf": D[NEW, r, i]["requiredAnyOf"], "raw": D[NEW, r, i]["raw"]} if D[NEW, r, i]["outcome"] == "SUCCESS" else {}),
                  "latencyMs": D[NEW, r, i]["durationMs"]} for i in G]
        first = D[NEW, r, next(iter(G))]
        (OUT / "predictions" / f"luna-none-v{VERSION}-r{r}.json").write_text(json.dumps({
            "promptVersion": VERSION, "model": first["responseModel"], "parameters": first["parameters"], "runAt": first["runAt"],
            "postings": len(items), "failed": sum("error" in x for x in items), "items": items,
        }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    L = ["AI 초안 — 검토: 미완료", "", f"# 프롬프트 v{VERSION} 결과 (gpt-6-luna, reasoning none)", "",
         "공고마다 3회. `eval/compare_prompts.py`가 만든 파일이라 직접 고치지 않는다.", ""]
    groups = {"31건 (합격 판정)": set(G), "28건 (9·16·17 제외)": set(G) - {9, 16, 17}, "17건 (v6 예시에 문장이 없던 공고)": set(G) - LEAKED}
    for title, ids in groups.items():
        rows, mean = [], {}
        for n in RUNS:
            per = []
            for r in rounds:
                preds = {i: skills(D[n, r, i]) for i in ids}
                per.append(sc.summarize(sc.score([g for g in gt if g["jobPostingId"] in ids], preds, None, norm, concepts, certs)[0]))
            avg = {(k, j): st.mean(s[k][j] for s in per) for k in "mrp" for j in (3, 4, 5)}
            mean[n] = avg["m", 5], avg["r", 5]
            rows.append([n, *(f"{avg[k, j]:.3f}" for k in "mr" for j in (3, 4, 5)), f"{avg['p', 5]:.3f}", f"{st.mean(s['level_acc'] for s in per):.3f}",
                         " / ".join(f"{s['m'][5]:.3f}" for s in per), " / ".join(f"{s['r'][5]:.3f}" for s in per)])
        L += [f"## 정확도: {title}", ""]
        L += table(["조건", "통합 P", "통합 R", "통합 F1", "필수 P", "필수 R", "필수 F1", "우대 F1", "레벨 정확도", "회차별 통합 F1", "회차별 필수 F1"], rows)
        dm, dr = (mean[NEW][k] - mean[BASE][k] for k in (0, 1))
        line = f"v{VERSION} − gpt-4o v6: 통합 {dm:+.4f}, 필수 {dr:+.4f}"
        if len(ids) == len(G):
            line += f" → **{'합격' if min(dm, dr) >= -MARGIN else '불합격'}** (둘 다 -0.01 이상이면 합격)"
        L += [line, ""]

    # 오류 방향
    rows = []
    for n in RUNS:
        cnt = {k: [] for k in ("up", "down", "fp", "miss", "dup", "dup_posts")}
        for r in rounds:
            c = Counter()
            for i in G:
                (req, pref), (tr, tp) = keys(n, r, i), truth[i]
                only = pref - req
                c["up"] += len(req & tp)
                c["down"] += len(only & tr)
                c["fp"] += len((req | pref) - tr - tp)
                c["miss"] += len((tr | tp) - req - pref)
                dup = judge[n, r, i]["duplicated"] if (n, r, i) in judge else []
                c["dup"] += len(dup)
                c["dup_posts"] += bool(dup)
            for k in cnt:
                cnt[k].append(c[k])
        rows.append([n] + [f"{sum(v)} ({'/'.join(map(str, v))})" for v in cnt.values()])
    L += ["## 오류 방향", "", "3회 합계 (회차별).", ""]
    L += table(["조건", "우대를 필수로", "필수를 우대로", "정답에 없는 기술", "아예 놓친 기술", "필수·우대 중복 기술", "중복 있는 공고"], rows)

    def moved(direction):
        out = []
        for i in G:
            tr, tp = truth[i]
            row = []
            for n in RUNS:
                c = Counter()
                for r in rounds:
                    req, pref = keys(n, r, i)
                    c.update(req & tp if direction == "up" else (pref - req) & tr)
                row.append(", ".join(f"{norm.show(k)}×{v}" for k, v in sorted(c.items())) or "-")
            if row[2] != "-":
                out.append([f"{i} {company[i]}", *row])
        return out

    L += [f"### v{VERSION}에서 남은 우대→필수", ""] + table(["공고", *RUNS], moved("up"))
    L += [f"### v{VERSION}에서 필수→우대", ""] + table(["공고", *RUNS], moved("down"))

    # 자격증·경력·직무
    def content(n, r, i):
        d = D[n, r, i]
        return json.loads(d["response"]["choices"][0]["message"]["content"]) if d["outcome"] == "SUCCESS" else {}

    def values(n, i, f):
        c = Counter(json.dumps(sorted(v) if isinstance(v := content(n, r, i).get(f), list) else v, ensure_ascii=False) for r in rounds)
        return c

    rows = []
    for i in G:
        for f in OTHER_FIELDS:
            v = [values(n, i, f) for n in RUNS]
            if v[1] != v[2]:
                rows.append([f"{i} {company[i]}", f, *(" / ".join(f"{k}×{m}" for k, m in c.most_common()) for c in v)])
    L += [f"## 자격증·경력·직무가 v{VERSION - 1}(luna none)와 달라진 공고", "", "후처리 전 응답 값과 3회 중 나온 횟수.", ""]
    L += table(["공고", "항목", *RUNS], rows)

    # 판정
    rows = []
    for i in G:
        cells = [" / ".join(f"{judge[n, r, i]['asIs']['verdict']} {judge[n, r, i]['asIs']['totalScore']:.1f}" for r in rounds) for n in RUNS]
        verdicts = [{judge[n, r, i]["asIs"]["verdict"] for r in rounds} for n in RUNS]
        ref = {judge[NEW, r, i]["groundTruth"]["verdict"] for r in rounds}
        if len(set().union(*verdicts, ref)) > 1:
            rows.append([f"{i} {company[i]}", " / ".join(sorted(ref)), *cells])
    L += ["## 판정 (참고용)", ""]
    L += table(["조건", "정답셋 기술 판정과 일치 (회차별)", "펼친 총점 평균", "정답셋 총점 평균"], [[
        n, " / ".join(f"{sum(judge[n, r, i]['asIs']['verdict'] == judge[n, r, i]['groundTruth']['verdict'] for i in G)}/{len(G)}" for r in rounds),
        *(f"{st.mean(judge[n, r, i][k]['totalScore'] for r in rounds for i in G):.1f}" for k in ("flattened", "groundTruth"))] for n in RUNS])
    L += ["조건이나 정답셋 사이에 판정이 갈린 공고:", ""] + table(["공고", "정답셋 기술", *RUNS], rows)

    # 일치율·비용·시간·실패
    rows = []
    for n in RUNS:
        ds = [D[n, r, i] for r in rounds for i in G]
        same = sum(len({(frozenset(a), frozenset(b - a)) for a, b in (keys(n, r, i) for r in rounds)}) == 1 for i in G)
        t = [d["durationMs"] for d in ds]
        rows.append([n, f"{same}/{len(G)} ({same / len(G):.0%})", f"{st.mean(t):,.0f}", f"{pct(t, 95):,}", f"${sum(d['costUsd'] for d in ds):.4f}",
                     f"${sum(d['costWithoutCacheUsd'] for d in ds):.4f}", dict(Counter(d["outcome"] for d in ds))])
    L += ["## 일치율·응답 시간·비용", ""]
    L += table(["조건", "3회 모두 같은 공고", "평균 ms", "p95 ms", "실제 비용", "캐시 없음 가정", "결과"], rows)

    (OUT / f"results-v{VERSION}.md").write_text("\n".join(L), encoding="utf-8")
    print("\n".join(L))


if __name__ == "__main__":
    main()
