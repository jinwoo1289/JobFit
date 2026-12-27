#!/usr/bin/env python3
"""모델 비교 집계. LLM을 부르지 않는다. 조건·합격 기준은 eval/model-comparison/README.md 참고.

사용법 (레포 루트에서):
    python eval/compare_models.py eval/model-comparison/raw/main

읽는 것: <raw>/extraction, <raw>/reasoning, <raw>/judge.json(있으면)
쓰는 것:
    eval/model-comparison/results.md                 비교표
    eval/model-comparison/predictions/<조건>-r<N>.json 기술 목록 (score.py 입력 형식, 응답 원문 없음)
    <raw>/blind.md, <raw>/blind_key.json             근거 블라인드 비교와 대응표 (로컬 전용)
"""
import json
import random
import statistics as st
import sys
from collections import Counter, defaultdict
from pathlib import Path

import score as sc

HERE = Path(__file__).resolve().parent
OUT = HERE / "model-comparison"
CONDS = ["gpt-4o", "luna-none", "luna-low"]
BASE = CONDS[0]
MARGIN = 0.01


def load(root):
    """(조건, 회차, 공고) → 시도 목록. 마지막 시도가 최종 결과다."""
    calls = defaultdict(list)
    for f in sorted(root.rglob("*.a?.json")):
        d = json.loads(f.read_text(encoding="utf-8"))
        calls[d["condition"], d["round"], d["jobPostingId"]].append(d)
    return calls


def table(header, rows):
    return ["| " + " | ".join(header) + " |", "|" + "---|" * len(header)] + \
           ["| " + " | ".join(str(c) for c in r) + " |" for r in rows] + [""]


def pct(values, q):
    v = sorted(values)
    return v[min(len(v) - 1, max(0, -(-len(v) * q // 100) - 1))]


def main():
    raw = Path(sys.argv[1])
    calls = load(raw / "extraction")
    gt = json.loads((HERE / "ground_truth.json").read_text(encoding="utf-8"))
    ids = [g["jobPostingId"] for g in gt]
    company = {g["jobPostingId"]: g["company"] for g in gt}
    aliases, concepts, certs = sc.load_vocab(HERE / "vocab.json")
    norm = sc.Normalizer(aliases, [s for g in gt for s in g["required"] + g["preferred"]])
    rounds = sorted({k[1] for k in calls})
    final = {k: v[-1] for k, v in calls.items()}

    absent = [(c, r, i) for c in CONDS for r in rounds for i in ids if (c, r, i) not in final]
    infra = [k for k, d in final.items() if d["outcome"].startswith("INFRA_")]
    if absent or infra:
        raise SystemExit(f"채점하지 않음. 빠진 호출 {absent}, 재실행도 인프라 오류 {infra}")

    L = ["AI 초안 — 검토: 미완료", "", "# 모델 비교 결과", "",
         f"공고 {len(ids)}건 × {len(rounds)}회. `eval/compare_models.py`가 만든 파일이라 직접 고치지 않는다.", ""]

    # 정확도
    (OUT / "predictions").mkdir(parents=True, exist_ok=True)
    f1 = defaultdict(lambda: defaultdict(list))
    rows, means = [], {}
    for c in CONDS:
        per = []
        for r in rounds:
            items = []
            for i in ids:
                d = final[c, r, i]
                ok = d["outcome"] == "SUCCESS"
                item = {"jobPostingId": i, "required": d["required"] if ok else [], "preferred": d["preferred"] if ok else [],
                        "latencyMs": d["durationMs"]}
                if ok:
                    item |= {"requiredAnyOf": d["requiredAnyOf"], "raw": d["raw"]}
                else:
                    item["error"] = d["outcome"]
                items.append(item)
            (OUT / "predictions" / f"{c}-r{r}.json").write_text(json.dumps({
                "promptVersion": 6, "model": final[c, r, ids[0]]["responseModel"],
                "parameters": final[c, r, ids[0]]["parameters"], "runAt": final[c, r, ids[0]]["runAt"],
                "postings": len(items), "failed": sum("error" in x for x in items), "items": items,
            }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            preds = {x["jobPostingId"]: {"required": x["required"], "preferred": x["preferred"], "error": x.get("error")} for x in items}
            s = sc.summarize(sc.score(gt, preds, None, norm, concepts, certs)[0])
            per.append(s)
            rows.append([c, r, *(f"{v:.3f}" for v in s["m"][3:]), "/".join(map(str, s["m"][:3])),
                         *(f"{v:.3f}" for v in s["r"][3:]), "/".join(map(str, s["r"][:3])), f"{s['p'][5]:.3f}", f"{s['level_acc']:.3f}"])
        avg = lambda k, j: st.mean(s[k][j] for s in per)
        means[c] = (avg("m", 5), avg("r", 5))
        rows.append([f"**{c}**", "**평균**", *(f"**{avg('m', j):.3f}**" for j in (3, 4, 5)), "",
                     *(f"**{avg('r', j):.3f}**" for j in (3, 4, 5)), "", f"**{avg('p', 5):.3f}**",
                     f"**{st.mean(s['level_acc'] for s in per):.3f}**"])

    verdict = []
    for c in CONDS[1:]:
        dm, dr = means[c][0] - means[BASE][0], means[c][1] - means[BASE][1]
        ok = dm >= -MARGIN and dr >= -MARGIN
        verdict.append([c, f"{dm:+.4f}", "통과" if dm >= -MARGIN else "미달", f"{dr:+.4f}", "통과" if dr >= -MARGIN else "미달",
                        "**합격**" if ok else "**불합격**"])
    L += ["## 합격 기준 (gpt-4o 3회 평균보다 0.01 넘게 떨어지지 않을 것)", ""]
    L += table(["조건", "통합 F1 차이", "", "필수 F1 차이", "", "판정"], verdict)
    L += ["## 정확도", ""]
    L += table(["조건", "회차", "통합 P", "통합 R", "통합 F1", "TP/FP/FN", "필수 P", "필수 R", "필수 F1", "필수 TP/FP/FN", "우대 F1", "레벨 정확도"], rows)

    # 일치율
    def sets(c, r, i):
        d = final[c, r, i]
        if d["outcome"] != "SUCCESS":
            return None
        req = frozenset(norm.key(s) for s in d["required"])
        return req, frozenset(norm.key(s) for s in d["preferred"]) - req

    rows = []
    for c in CONDS:
        res = {i: [sets(c, r, i) for r in rounds] for i in ids}
        clean = {i: v for i, v in res.items() if None not in v}
        both = sum(len(set(v)) == 1 for v in clean.values())
        req = sum(len({x[0] for x in v}) == 1 for v in clean.values())
        rows.append([c, f"{both}/{len(ids)} ({both/len(ids):.0%})", f"{req}/{len(ids)} ({req/len(ids):.0%})"])
    L += ["## 3회 결과 일치율", "", "별칭 정규화 후 3회가 모두 같은 공고 비율. 모델 실패가 있는 공고는 불일치로 센다.", ""]
    L += table(["조건", "필수·우대 모두 같음", "필수만 같음"], rows)

    # 토큰·비용·시간. 비용은 인프라 재실행 등 모든 시도를 합친다.
    rows, lat = [], []
    for c in CONDS:
        for r in [*rounds, "전체"]:
            ds = [d for (cc, rr, _), v in calls.items() if cc == c and (r == "전체" or rr == r) for d in v]
            us = [d["response"].get("usage", {}) if isinstance(d["response"], dict) else {} for d in ds]
            total = lambda *path: sum(_dig(u, path) for u in us)
            rows.append([c, r, len(ds), f"{total('prompt_tokens'):,}", f"{total('prompt_tokens_details', 'cached_tokens'):,}",
                         f"{total('prompt_tokens_details', 'cache_write_tokens'):,}", f"{total('completion_tokens'):,}",
                         f"{total('completion_tokens_details', 'reasoning_tokens'):,}",
                         f"${sum(d['costUsd'] for d in ds):.4f}", f"${sum(d['costWithoutCacheUsd'] for d in ds):.4f}"])
            t = [final[c, x, i]["durationMs"] for x in rounds if r in (x, "전체") for i in ids]
            lat.append([c, r, len(t), f"{st.mean(t):,.0f}", f"{st.median(t):,.0f}", f"{pct(t, 95):,}", f"{max(t):,}"])
    L += ["## 토큰·비용", "", "출력 토큰은 추론 토큰을 포함한다. 캐시 없음 가정은 모든 입력을 일반 입력 단가로 계산한 값이다.", ""]
    L += table(["조건", "회차", "호출", "입력", "캐시 읽기", "캐시 쓰기", "출력", "추론", "실제 비용", "캐시 없음 가정"], rows)
    L += ["## 응답 시간 (ms)", ""] + table(["조건", "회차", "표본", "평균", "p50", "p95", "최대"], lat)

    # 실패·모델 이름·원문 겹침
    rows = []
    for c in CONDS:
        ds = [d for (cc, _, _), v in calls.items() if cc == c for d in v]
        o = Counter(d["outcome"] for d in ds)
        rows.append([c, ", ".join(sorted({str(d["responseModel"]) for d in ds})),
                     *(o[k] for k in ("INFRA_NETWORK", "INFRA_TIMEOUT", "INFRA_429", "INFRA_5XX", "MODEL_SCHEMA", "MODEL_REFUSAL", "MODEL_LENGTH")),
                     max(len(d["longestPostingOverlap"]) for d in ds)])
    L += ["## 실패와 응답 모델", ""]
    L += table(["조건", "응답한 모델 이름", "네트워크", "타임아웃", "429", "5xx", "스키마 위반", "거절", "잘림", "공고와 가장 길게 겹친 글자 수"], rows)

    # 필수·우대 중복과 판정 (ModelComparisonJudge 결과)
    judge_file = raw / "judge.json"
    if judge_file.exists():
        J = {(j["condition"], j["round"], j["jobPostingId"]): j for j in json.loads(judge_file.read_text(encoding="utf-8"))}
        rows = []
        for c in CONDS:
            for r in rounds:
                js = [J[c, r, i] for i in ids if (c, r, i) in J]
                dup = [j for j in js if j["duplicated"]]
                delta = [abs(j["asIs"]["totalScore"] - j["withoutDuplicates"]["totalScore"]) for j in dup]
                rows.append([c, r, len(dup), sum(len(j["duplicated"]) for j in dup),
                             sum(j["asIs"]["verdict"] != j["withoutDuplicates"]["verdict"] for j in dup),
                             sum(d > 0.05 for d in delta), f"{max(delta, default=0):.1f}"])
        L += ["## 필수·우대 중복", "", "우대에서 중복 기술을 뺐을 때와 비교했다. 로컬 프로필 1개 기준이고, 마감 전 시각으로 고정해 판정했다.", ""]
        L += table(["조건", "회차", "중복 있는 공고", "중복 기술 수", "판정이 달라지는 공고", "총점이 달라지는 공고", "총점 최대 차이"], rows)

        rows = []
        for c in CONDS[1:]:
            for r in rounds:
                pair = [(J[BASE, r, i]["asIs"], J[c, r, i]["asIs"]) for i in ids if (BASE, r, i) in J and (c, r, i) in J]
                d = [abs(a["totalScore"] - b["totalScore"]) for a, b in pair]
                rows.append([c, r, len(pair), sum(a["verdict"] != b["verdict"] for a, b in pair), f"{st.mean(d):.1f}", f"{max(d):.1f}"])
        same = [[J[BASE, r, i]["asIs"] for r in rounds] for i in ids if all((BASE, r, i) in J for r in rounds)]
        wob = [max(x["totalScore"] for x in v) - min(x["totalScore"] for x in v) for v in same]
        L += ["## gpt-4o와의 판정·총점 차이", ""]
        L += table(["조건", "회차", "공고", "판정이 다른 공고", "총점 차이 평균", "총점 차이 최대"], rows)
        L += [f"참고: gpt-4o끼리 3회를 비교하면 판정이 달라진 공고 {sum(len({x['verdict'] for x in v}) > 1 for v in same)}건, "
              f"총점 폭은 평균 {st.mean(wob):.1f}, 최대 {max(wob):.1f}.", ""]

        # 정답셋 기술을 넣은 판정과의 일치 (참고용)
        rows = []
        for c in CONDS:
            for r in rounds:
                js = [J[c, r, i] for i in ids if (c, r, i) in J]
                gap = [abs(j["flattened"]["totalScore"] - j["groundTruth"]["totalScore"]) for j in js]
                rows.append([c, r, f"{sum(j['asIs']['verdict'] == j['groundTruth']['verdict'] for j in js)}/{len(ids)}",
                             f"{st.mean(gap):.1f}", f"{max(gap):.1f}"])
        L += ["## 참고: 정답셋 기술을 넣었을 때의 판정과 비교", "",
              "합격 기준에는 쓰지 않는다. 정답셋에는 기술만 있어 경력·자격증·직무는 각 응답 값을 그대로 뒀다. "
              "정답셋에 택1 그룹이 없어, 총점은 양쪽 모두 그룹을 펼쳐 비교했다.", ""]
        L += table(["조건", "회차", "판정 일치", "총점 차이 평균", "총점 차이 최대"], rows)
        ref = {i: {J[k]["groundTruth"]["verdict"] for k in J if k[2] == i} for i in ids}
        mixed = [i for i in ids if len(ref[i]) > 1]
        counts = Counter(next(iter(v)) for v in ref.values() if len(v) == 1)
        L += [f"정답셋 기준 판정: {dict(counts)}. 응답에 따라 정답셋 기준 판정 자체가 달라진 공고: {mixed or '없음'}.", ""]
        off = [i for i in ids if any(J[k]["asIs"]["verdict"] != J[k]["groundTruth"]["verdict"] for k in J if k[2] == i)]
        show = lambda c, i, k: " / ".join(f"{J[c, r, i][k]['verdict']} {J[c, r, i][k]['totalScore']:.1f}" for r in rounds)
        L += ["판정이 한 번이라도 어긋난 공고 (회차별 판정과 총점):", ""]
        L += table(["공고", "정답셋 기술", *CONDS], [[f"{i} {company[i]}", " / ".join(sorted(ref[i])), *(show(c, i, "asIs") for c in CONDS)] for i in off])

    # 차이가 큰 공고 5개: (기술, 필수/우대)별 3회 등장 횟수 차이의 합
    def freq(c, i):
        cnt = Counter()
        for r in rounds:
            s = sets(c, r, i)
            if s:
                cnt.update([(k, "필수") for k in s[0]] + [(k, "우대") for k in s[1]])
        return cnt

    F = {(c, i): freq(c, i) for c in CONDS for i in ids}
    diff = {i: sum(abs(F[c, i][k] - F[BASE, i][k]) for c in CONDS[1:] for k in F[c, i].keys() | F[BASE, i].keys()) for i in ids}
    L += ["## gpt-4o와 차이가 큰 공고 5개", "", "숫자는 3회 중 나온 횟수. 세 조건이 모두 같은 기술은 뺐다.", ""]
    G = {g["jobPostingId"]: g for g in gt}
    for i in sorted(ids, key=lambda i: -diff[i])[:5]:
        req = {norm.key(s) for s in G[i]["required"]}
        pref = {norm.key(s) for s in G[i]["preferred"]} - req
        rows = []
        for k in sorted({k for c in CONDS for k, _ in F[c, i]} | req | pref):
            cells = [" ".join(f"{lv}{F[c, i][k, lv]}" for lv in ("필수", "우대") if F[c, i][k, lv]) or "-" for c in CONDS]
            if len(set(cells)) > 1:
                rows.append([norm.show(k), "필수" if k in req else "우대" if k in pref else "정답 아님", *cells])
        L += [f"### {i} {company[i]}", ""] + table(["기술", "정답", *CONDS], rows)

    (OUT / "results.md").write_text("\n".join(L), encoding="utf-8")
    print("\n".join(L))
    blind(raw, company)


def _dig(d, path):
    for p in path:
        d = (d or {}).get(p)
    return d or 0


def blind(raw, company):
    """공고마다 조건 순서를 섞는다. 대응표는 파일에만 쓰고 출력하지 않는다. 이미 섞었으면 다시 섞지 않는다."""
    if (raw / "blind.md").exists() or not (raw / "reasoning").exists():
        return
    calls = load(raw / "reasoning")
    key, L = {}, []
    for i in sorted({k[2] for k in calls}):
        order = random.SystemRandom().sample(CONDS, len(CONDS))
        key[i] = dict(zip("ABC", order))
        L += [f"## 공고 {i} {company.get(i, '')}", ""]
        for label, c in key[i].items():
            d = calls[c, 1, i][-1]
            L.append(f"**{label}**")
            if d["outcome"] != "SUCCESS":
                L += [f"- (실패: {d['outcome']})", ""]
                continue
            points = json.loads(d["response"]["choices"][0]["message"]["content"]).get("checkPoints") or []
            L += [f"- {p}" for p in points] or ["- (빈 목록)"]
            L.append("")
    (raw / "blind.md").write_text("\n".join(L), encoding="utf-8")
    (raw / "blind_key.json").write_text(json.dumps(key, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"블라인드 비교: {raw / 'blind.md'}")


if __name__ == "__main__":
    main()
