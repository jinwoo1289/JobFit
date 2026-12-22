package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementExtractor;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementParser;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.fail;

/**
 * 추출 후처리(개념어 필터 등)를 바꿨을 때 요건 추출 정확도가 떨어지면 실패하는 회귀 테스트.
 *
 * predictions 파일의 items[].raw(후처리 전 LLM 원본)에 현재 {@link JobRequirementExtractor#postProcess}를 다시 적용하고,
 * eval/score.py와 같은 규칙으로 ground_truth.json과 비교해 TP·FP·FN·필수 FN을 센다. LLM은 호출하지 않는다.
 * 바깥 required/preferred는 저장 당시에 이미 후처리된 값이라 현재 후처리를 검증하지 못하므로 쓰지 않는다.
 *
 * 기준값은 eval/regression-baseline.json에 둔다. 통과/실패 판정:
 * - TP·FP·FN(통합)·필수 FN은 정수 기준과 비교한다.
 * - 필수 FN은 목록도 비교한다. knownErrors에 없는 필수 FN이 하나라도 생기면 합계가 기준 이하여도 실패한다
 *   (필수 누락은 사용자를 실제보다 잘 맞는 것처럼 보이게 하므로, 다른 필수 FN이 해결돼 합계가 같아도 넘어가지 않는다).
 * - FP·통합 FN 목록과 F1은 실패 메시지에 보여 주기만 한다.
 *
 * 보호 범위: 저장된 raw에 대한 기술 목록 후처리(개념어 필터, 택1 그룹 정리)만 검증한다.
 * 범위 밖: jobCategory 후처리(IT 공고 OTHER 불신 가드) 경로(raw에 jobCategory가 없어 타지 않음),
 * 프롬프트·모델 변경(LLM을 다시 부르지 않으므로 raw가 그대로임), 판정·점수 계산.
 */
class ExtractionRegressionTest {

    private static final Path BASELINE = Path.of("eval/regression-baseline.json");
    private static final Path GROUND_TRUTH = Path.of("eval/ground_truth.json");
    private static final Path VOCAB = Path.of("eval/vocab.json");
    private static final Pattern WHITESPACE = Pattern.compile("(?U)\\s+");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void postProcessOnStoredRaw_meetsRegressionBaseline() throws Exception {
        JsonNode baseline = readJson(BASELINE);
        JsonNode groundTruth = readJson(GROUND_TRUTH);
        JsonNode predictions = readJson(Path.of(baseline.get("predictions").asString()));
        Normalizer normalizer = Normalizer.from(readJson(VOCAB), groundTruth);

        JobRequirementExtractor extractor = new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    throw new IllegalStateException("회귀 테스트는 저장된 raw만 쓰며 LLM을 호출하면 안 된다");
                },
                new JobRequirementParser(),
                objectMapper,
                Mockito.mock(JobRequirementExtractionRepository.class)
        );
        Map<Long, Prediction> predicted = postProcessAll(extractor, predictions);

        Totals totals = new Totals();
        List<String> changes = new ArrayList<>();
        List<String> newRequiredFn = new ArrayList<>();
        JsonNode knownErrors = baseline.path("knownErrors");
        JsonNode known = knownErrors.path("byPosting");
        for (JsonNode g : groundTruth) {
            long id = g.get("jobPostingId").asLong();
            String company = g.get("company").asString();
            JsonNode knownForPosting = known.path(String.valueOf(id));
            PostingErrors errors = score(g, predicted.get(id), normalizer, totals);
            describeChanges(id, company, errors, knownForPosting, normalizer, changes);
            Set<String> added = minus(errors.requiredFn(), normalizer.keys(knownForPosting.path("requiredFn")));
            if (!added.isEmpty()) {
                newRequiredFn.add("id " + id + " " + company + " " + normalizer.show(added));
            }
        }

        JsonNode thresholds = baseline.get("thresholds");
        List<String> violations = new ArrayList<>();
        checkMin(violations, "TP(통합)", totals.tp, thresholds.get("tp"));
        checkMax(violations, "FP(통합)", totals.fp, thresholds.get("fp"));
        checkMax(violations, "FN(통합)", totals.fn, thresholds.get("fn"));
        checkMax(violations, "FN(필수)", totals.requiredFn, thresholds.get("requiredFn"));
        if (!newRequiredFn.isEmpty()) {
            violations.add("- knownErrors에 없는 새 필수 FN (합계와 관계없이 실패): " + String.join(", ", newRequiredFn)
                    + " (knownErrors 변경 " + knownErrors.path("changedAt").asString()
                    + ", 이유: " + knownErrors.path("reason").asString() + ")");
        }

        if (!violations.isEmpty()) {
            fail(String.join("\n",
                    "추출 정확도가 기준(" + BASELINE + ")보다 떨어졌다.",
                    String.join("\n", violations),
                    totals.summary(),
                    "공고별 변화 (knownErrors 대비):",
                    changes.isEmpty() ? "  (없음)" : String.join("\n", changes),
                    "의도한 변화라면 " + BASELINE + "의 기준·knownErrors와 changedAt·reason을 고칠 것."));
        }
    }

    // ExtractionEvalRunner.reprocessAll과 같은 방식: raw 복원(toRawExtraction) → 현재 후처리 → 채점용 필수 목록(requiredForScoring).
    // raw에는 jobCategory가 없어 postProcess의 IT 가드는 공고를 읽지 않으므로, 공고 원문 없이 빈 공고를 넘긴다.
    private Map<Long, Prediction> postProcessAll(JobRequirementExtractor extractor, JsonNode predictions) {
        Map<Long, Prediction> predicted = new HashMap<>();
        for (JsonNode item : predictions.get("items")) {
            long id = item.get("jobPostingId").asLong();
            JsonNode raw = item.get("raw");
            if (item.hasNonNull("error") || raw == null || raw.isNull()) {
                continue; // score.py처럼 예측 없음으로 보고 정답 기술을 모두 누락으로 센다
            }
            JobRequirementExtraction processed = extractor.postProcess(
                    placeholderPosting(id), ExtractionEvalRunner.toRawExtraction(raw));
            predicted.put(id, new Prediction(
                    ExtractionEvalRunner.requiredForScoring(processed), processed.preferredSkills()));
        }
        return predicted;
    }

    // eval/score.py의 score()와 같은 규칙: 별칭 정규화 후 집합 비교, 우대는 필수와 겹치는 기술을 뺀다.
    private PostingErrors score(JsonNode g, Prediction p, Normalizer n, Totals totals) {
        Set<String> gReq = n.keys(g.get("required"));
        Set<String> gPref = minus(n.keys(g.get("preferred")), gReq);
        Set<String> pReq = p == null ? Set.of() : n.keys(p.required());
        Set<String> pPref = p == null ? Set.of() : minus(n.keys(p.preferred()), pReq);
        Set<String> gAll = union(gReq, gPref);
        Set<String> pAll = union(pReq, pPref);

        PostingErrors errors = new PostingErrors(minus(pAll, gAll), minus(gAll, pAll), minus(gReq, pReq));
        totals.tp += intersect(gAll, pAll).size();
        totals.fp += errors.fp().size();
        totals.fn += errors.fn().size();
        totals.requiredTp += intersect(gReq, pReq).size();
        totals.requiredFp += minus(pReq, gReq).size();
        totals.requiredFn += errors.requiredFn().size();
        return errors;
    }

    private void describeChanges(long id, String company, PostingErrors now, JsonNode known, Normalizer n, List<String> out) {
        List<String> parts = new ArrayList<>();
        addDiff(parts, "FP", now.fp(), n.keys(known.path("fp")), n);
        addDiff(parts, "FN", now.fn(), n.keys(known.path("fn")), n);
        addDiff(parts, "필수 FN", now.requiredFn(), n.keys(known.path("requiredFn")), n);
        if (!parts.isEmpty()) {
            out.add("  id " + id + " " + company + ": " + String.join(" / ", parts));
        }
    }

    private void addDiff(List<String> parts, String label, Set<String> now, Set<String> known, Normalizer n) {
        Set<String> added = minus(now, known);
        Set<String> resolved = minus(known, now);
        if (!added.isEmpty()) {
            parts.add("새 " + label + " " + n.show(added));
        }
        if (!resolved.isEmpty()) {
            parts.add("해결된 " + label + " " + n.show(resolved));
        }
    }

    private static void checkMin(List<String> violations, String label, int actual, JsonNode rule) {
        int min = rule.get("min").asInt();
        if (actual < min) {
            violations.add("- " + label + " " + actual + " < 기준 " + min + ruleSource(rule));
        }
    }

    private static void checkMax(List<String> violations, String label, int actual, JsonNode rule) {
        int max = rule.get("max").asInt();
        if (actual > max) {
            violations.add("- " + label + " " + actual + " > 기준 " + max + ruleSource(rule));
        }
    }

    private static String ruleSource(JsonNode rule) {
        return " (기준 변경 " + rule.path("changedAt").asString() + ", 이유: " + rule.path("reason").asString() + ")";
    }

    private JsonNode readJson(Path path) throws Exception {
        return objectMapper.readTree(Files.readString(path));
    }

    private static JobPosting placeholderPosting(long id) {
        return new JobPosting(JobSource.SARAMIN, "eval-" + id, "", "", "", "", "", "", "", "",
                CloseType.FIXED_DATE, LocalDateTime.parse("2026-01-01T00:00:00"));
    }

    private static Set<String> minus(Set<String> a, Set<String> b) {
        Set<String> result = new TreeSet<>(a);
        result.removeAll(b);
        return result;
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> result = new TreeSet<>(a);
        result.addAll(b);
        return result;
    }

    private static Set<String> intersect(Set<String> a, Set<String> b) {
        Set<String> result = new TreeSet<>(a);
        result.retainAll(b);
        return result;
    }

    private record Prediction(List<String> required, List<String> preferred) {
    }

    private record PostingErrors(Set<String> fp, Set<String> fn, Set<String> requiredFn) {
    }

    private static final class Totals {
        int tp, fp, fn, requiredTp, requiredFp, requiredFn;

        String summary() {
            return String.format(Locale.ROOT, "현재: 통합 TP %d / FP %d / FN %d (F1 %.3f), 필수 TP %d / FP %d / FN %d (F1 %.3f)",
                    tp, fp, fn, f1(tp, fp, fn), requiredTp, requiredFp, requiredFn, f1(requiredTp, requiredFp, requiredFn));
        }

        private static double f1(int tp, int fp, int fn) {
            double p = tp + fp == 0 ? 0 : (double) tp / (tp + fp);
            double r = tp + fn == 0 ? 0 : (double) tp / (tp + fn);
            return p + r == 0 ? 0 : 2 * p * r / (p + r);
        }
    }

    // eval/score.py의 strict_key·Normalizer와 같은 규칙.
    private static final class Normalizer {
        private final Map<String, String> aliases;
        private final Map<String, String> display;

        private Normalizer(Map<String, String> aliases, Map<String, String> display) {
            this.aliases = aliases;
            this.display = display;
        }

        static Normalizer from(JsonNode vocab, JsonNode groundTruth) {
            Map<String, String> aliases = new HashMap<>();
            for (Map.Entry<String, JsonNode> e : vocab.get("aliases").properties()) {
                aliases.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue().asString());
            }
            // 정답에 나온 표기를 표시 이름으로 쓰고, 없으면 별칭의 정규형을 쓴다.
            Map<String, String> display = new LinkedHashMap<>();
            for (JsonNode g : groundTruth) {
                for (JsonNode s : g.get("required")) display.put(strictKey(s.asString()), s.asString());
                for (JsonNode s : g.get("preferred")) display.put(strictKey(s.asString()), s.asString());
            }
            for (String target : aliases.values()) {
                display.putIfAbsent(strictKey(target), target);
            }
            return new Normalizer(aliases, display);
        }

        static String strictKey(String name) {
            return WHITESPACE.matcher(name.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
        }

        String key(String name) {
            String k = strictKey(name);
            return aliases.containsKey(k) ? strictKey(aliases.get(k)) : k;
        }

        Set<String> keys(JsonNode array) {
            Set<String> keys = new LinkedHashSet<>();
            for (JsonNode s : array) keys.add(key(s.asString()));
            return keys;
        }

        Set<String> keys(List<String> names) {
            Set<String> keys = new LinkedHashSet<>();
            for (String s : names) keys.add(key(s));
            return keys;
        }

        String show(Set<String> keys) {
            return keys.stream().map(k -> display.getOrDefault(k, k)).toList().toString();
        }
    }
}
