package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.service.JobPostingSectionSplitter.SectionLine;
import com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection.COMBINED;
import static com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection.DUTY;
import static com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection.ETC;
import static com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection.PREFERRED;
import static com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection.REQUIRED;
import static com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection.TECH_STACK;
import static com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection.UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;

// 공고 문장은 모두 지어낸 것이다.
class JobPostingSectionSplitterTest {

    private final JobPostingSectionSplitter splitter = new JobPostingSectionSplitter();

    @ParameterizedTest
    @CsvSource({
            "[자격요건], REQUIRED",
            "자격요건, REQUIRED",
            "자격 요건, REQUIRED",
            "지원자격, REQUIRED",
            "[필요지식], REQUIRED",
            "■ 자격요건, REQUIRED",
            "자격요건:, REQUIRED",
            "▶ [자격요건] :, REQUIRED",
            "우대사항, PREFERRED",
            "필요 역량 (우대사항), PREFERRED",
            "[필요 역량 (우대사항)], PREFERRED",
            "[이런 경험을 반겨요(우대 조건)], PREFERRED",
            "[우대 자격증], PREFERRED",
            "자격 및 우대사항, COMBINED",
            "[자격요건/우대사항], COMBINED",
            "주요업무, DUTY",
            "[담당 업무], DUTY",
            "[직무수행내용], DUTY",
            "[기술 스택], TECH_STACK",
            "사용기술, TECH_STACK",
            "우리 팀 사용 기술, TECH_STACK",
            "기술 Stack, TECH_STACK",
            "* 기술 Stack, TECH_STACK",
            "Tech Stack, TECH_STACK",
            "[TECH STACK], TECH_STACK",
            "혜택 및 복지, ETC",
            "채용 전형, ETC",
            "[직업기초능력], ETC"
    })
    void split_knownHeading_changesSectionOfFollowingLines(String heading, JobPostingSection expected) {
        assertThat(splitter.split(heading + "\n배달 앱을 만들어 본 분")).containsExactly(
                new SectionLine(expected, true, heading),
                new SectionLine(expected, false, "배달 앱을 만들어 본 분"));
    }

    @Test
    void split_techStackHeadingInsideOtherSection_startsTechStackSection() {
        String description = """
                주요업무
                예약 서버 개발
                [기술 스택]
                Elixir
                자격요건
                서버를 운영해 본 분
                [사용기술]
                Redis
                """;

        assertThat(sectionOf(description, "예약 서버 개발")).isEqualTo(DUTY);
        assertThat(sectionOf(description, "Elixir")).isEqualTo(TECH_STACK);
        assertThat(sectionOf(description, "서버를 운영해 본 분")).isEqualTo(REQUIRED);
        assertThat(sectionOf(description, "Redis")).isEqualTo(TECH_STACK);
    }

    // "* 학력"처럼 자격요건을 나눠 적은 소제목은 자격요건을 끝내지 않고, "* 기술 Stack"은 끝낸다.
    @Test
    void split_symbolSubheadingsInRequiredSection_keepRequiredUntilTechStack() {
        String description = """
                [지원자격]
                * 학력
                학력은 보지 않아요
                * 경력
                서버를 두 해 이상 운영해 본 분
                * 자격요건
                Elixir로 서버를 만들어 본 분
                * 기술 Stack
                RDBMS, Redis
                """;

        assertThat(sectionOf(description, "학력은 보지 않아요")).isEqualTo(REQUIRED);
        assertThat(sectionOf(description, "서버를 두 해 이상 운영해 본 분")).isEqualTo(REQUIRED);
        assertThat(sectionOf(description, "Elixir로 서버를 만들어 본 분")).isEqualTo(REQUIRED);
        assertThat(sectionOf(description, "RDBMS, Redis")).isEqualTo(TECH_STACK);
    }

    @Test
    void split_unknownSubheading_inheritsSectionAbove() {
        String description = """
                우대사항
                Kafka를 써 본 분
                [이런 분을 찾습니다]
                기록을 꼼꼼히 남기는 분
                """;

        assertThat(sectionOf(description, "[이런 분을 찾습니다]")).isEqualTo(PREFERRED);
        assertThat(sectionOf(description, "기록을 꼼꼼히 남기는 분")).isEqualTo(PREFERRED);
    }

    // 기술스택은 짧은 목록이라, 뒤에 오는 모르는 제목은 다른 내용이 시작된 것으로 본다.
    @Test
    void split_unknownHeadingAfterTechStack_becomesUnknown() {
        String description = """
                우리 팀 사용 기술
                Elixir, Redis
                [이런 점이 즐거워요]
                매주 책을 함께 읽어요
                [작은 이야기]
                화분을 키워요
                자격요건
                서버를 운영해 본 분
                """;

        assertThat(sectionOf(description, "Elixir, Redis")).isEqualTo(TECH_STACK);
        assertThat(sectionOf(description, "[이런 점이 즐거워요]")).isEqualTo(UNKNOWN);
        assertThat(sectionOf(description, "매주 책을 함께 읽어요")).isEqualTo(UNKNOWN);
        assertThat(sectionOf(description, "화분을 키워요")).isEqualTo(UNKNOWN);
        assertThat(sectionOf(description, "서버를 운영해 본 분")).isEqualTo(REQUIRED);
    }

    // 대괄호 뒤에 내용이 이어지면 제목이 아니라 목록의 분류 표시로 보고 기술스택을 유지한다.
    @Test
    void split_bracketLabelWithBodyInTechStack_keepsTechStack() {
        assertThat(sectionOf("[기술 스택]\n[서버] Elixir", "[서버] Elixir")).isEqualTo(TECH_STACK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"혜택 및 복지", "채용 전형"})
    void split_benefitOrHiringHeading_endsPreferredSection(String heading) {
        String description = "우대사항\nKafka를 써 본 분\n" + heading + "\n간식을 드려요";

        assertThat(sectionOf(description, "Kafka를 써 본 분")).isEqualTo(PREFERRED);
        assertThat(sectionOf(description, "간식을 드려요")).isEqualTo(ETC);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Kafka 운영 경험 우대",
            "- 관련 전공자 우대",
            "Kafka 운영 경험 (우대사항)",
            "아래 우대사항에 해당하면 알려 주세요",
            "자격요건을 모두 채우지 못해도 지원할 수 있어요",
            "주요업무와 관련된 경험이 있는 분",
            "새로운 사용 기술을 빠르게 익히는 분"
    })
    void split_bodySentenceContainingHeadingWord_isNotHeading(String sentence) {
        assertThat(splitter.split("담당업무\n" + sentence + "\n다음 줄")).containsExactly(
                new SectionLine(DUTY, true, "담당업무"),
                new SectionLine(DUTY, false, sentence),
                new SectionLine(DUTY, false, "다음 줄"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"[자격요건] 서버를 운영해 본 분", "자격요건: 서버를 운영해 본 분"})
    void split_headingAndBodyOnSameLine_separatesThem(String line) {
        assertThat(sectionOf("주요업무\n" + line, "서버를 운영해 본 분")).isEqualTo(REQUIRED);
    }

    @Test
    void split_linesBeforeFirstKnownHeading_areUnknown() {
        assertThat(sectionOf("동네 가게를 잇는 팀입니다\n[자격요건]\nGo", "동네 가게를 잇는 팀입니다")).isEqualTo(UNKNOWN);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void split_noDescription_returnsEmpty(String description) {
        assertThat(splitter.split(description)).isEmpty();
    }

    @Test
    void split_combinedHeading_isSeparateKind() {
        assertThat(sectionOf("[자격 및 우대사항]\nDatadog", "Datadog")).isEqualTo(COMBINED);
    }

    private JobPostingSection sectionOf(String description, String text) {
        return splitter.split(description).stream()
                .filter(line -> line.text().equals(text))
                .map(SectionLine::section)
                .findFirst()
                .orElseThrow(() -> new AssertionError("줄을 찾지 못함: " + text));
    }
}
