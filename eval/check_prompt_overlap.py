#!/usr/bin/env python3
"""추출 프롬프트에 정답셋 공고 문장이 들어 있는지 확인한다. LLM을 부르지 않는다.

예시에 채점용 공고 문장이 있으면 그 공고의 답을 알려 준 셈이라 점수를 믿을 수 없다.
공백을 빼고 비교해 MIN_CHARS자 이상 겹치는 부분을 모두 출력하고, 하나라도 있으면 종료 코드 1로 끝난다.
기술명만 겹친 것과 섹션 제목은 문장이 아니므로 뺀다.

사용법 (레포 루트에서, 공고 본문은 로컬 DB에서 읽는다):
    docker exec jobfit-postgres psql -U jobfit -d jobfit -Atc \
      "select json_agg(json_build_object('id', id, 'd', description)) from job_postings" \
      | python eval/check_prompt_overlap.py

합성 공고처럼 정답셋에 없는 공고는 파일을 넘긴다 (전부 비교한다):
    python eval/check_prompt_overlap.py eval/synthetic/synthetic_postings.json
"""
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent / "src/main/java/com/jinwoo/jobfit/domain/evaluation/service/JobRequirementExtractor.java"
MIN_CHARS = 10
LONG_CHARS = 20


def squash(text):
    return re.sub(r"\s+", "", text).lower()


def overlaps(line, text):
    """line 안에서 text에도 있는 MIN_CHARS자 이상의 가장 긴 구간들."""
    found, i = [], 0
    while i + MIN_CHARS <= len(line):
        if line[i:i + MIN_CHARS] not in text:
            i += 1
            continue
        end = i + MIN_CHARS
        while end < len(line) and line[i:end + 1] in text:
            end += 1
        found.append(line[i:end])
        i = end
    return found


def ground_truth_postings():
    ids = {g["jobPostingId"] for g in json.loads((HERE / "ground_truth.json").read_text(encoding="utf-8"))}
    postings = {p["id"]: squash(p["d"] or "") for p in json.load(sys.stdin) if p["id"] in ids}
    if len(postings) != len(ids):
        raise SystemExit(f"정답셋 {len(ids)}건 중 {len(postings)}건만 읽음")
    return postings


def main():
    sys.stdin.reconfigure(encoding="utf-8")
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) > 1:
        postings = {p["externalId"]: squash(p["description"]) for p in json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))}
    else:
        postings = ground_truth_postings()

    source = SOURCE.read_text(encoding="utf-8")
    prompt = re.search(r'SYSTEM_PROMPT = """\n(.*?)"""', source, re.S).group(1)
    version = re.search(r"EXTRACTION_PROMPT_VERSION = (\d+)", source).group(1)
    hits = {}
    for number, line in enumerate(prompt.splitlines(), 1):
        for pid, text in postings.items():
            for part in overlaps(squash(line), text):
                # 한글이 5자 미만이면 기술명 하나가 겹친 것으로 본다. 단, 길면 공고의 목록을 옮겨 온 것이다.
                if len(re.findall("[가-힣]", part)) >= 5 or len(part) >= LONG_CHARS:
                    hits.setdefault((number, part), []).append(pid)
    print(f"프롬프트 v{version}, 공고 {len(postings)}건, 공백 빼고 {MIN_CHARS}자 이상 겹친 곳 {len(hits)}개")
    for (number, part), pids in sorted(hits.items()):
        print(f"  {number}행 공고 {pids}: {part}")
    if hits:
        print("겹친 공고:", sorted({p for v in hits.values() for p in v}))
        sys.exit(1)


if __name__ == "__main__":
    main()
