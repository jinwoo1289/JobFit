import { useState } from 'react'
import type { EvaluationResponse } from '../types'

interface ScoreItem {
  label: string
  name: string
  value: number
  excluded: boolean
  // 점수 옆에 보여줄 개수 근거 (예: "필수 기술 1개 중 0개 보유")
  detail?: string
  // 개수 근거 아래에 붙이는 점수 계산 설명
  hint?: string
}

interface JobCardProps {
  // 저장되지 않은 즉석 평가 결과도 받을 수 있도록 jobPostingId는 쓰지 않는다.
  result: Omit<EvaluationResponse, 'jobPostingId'>
  rank?: number
  // 없으면(즉석 평가) 지원 완료 체크를 숨긴다.
  onToggleApplied?: (nextApplied: boolean) => void
  isApplyPending?: boolean
  applyError?: string
  // 판정을 먼저 보여 주는 화면(즉석 평가)에서는 종합 점수를 작게 보조로 표시한다.
  scoreSecondary?: boolean
  // 마감일을 입력받지 않는 화면(즉석 평가)에서는 빈 마감일이 "채용시 마감"으로 보이지 않도록 마감 표시를 숨긴다.
  hideDeadline?: boolean
  // 지원 불가 사유를 카드 밖(판정 상자)에서 이미 보여 주는 화면에서는 카드 쪽 목록을 숨긴다.
  hideFailedReasons?: boolean
}

// "마감 11/17 (D-15)" / "마감 10/25 (종료)" / "채용시 마감".
// 남은 날 수(daysUntilDeadline)와 마감 여부(expired)는 서버 Clock 기준 값을 그대로 쓰고, 브라우저 시간으로 계산하지 않는다.
// 날짜는 "2026-11-17T23:59:59" 문자열에서 시간대 변환 없이 월/일만 꺼낸다.
function formatDeadline(result: Omit<EvaluationResponse, 'jobPostingId'>): string {
  const match = result.expirationAt?.match(/^\d{4}-(\d{2})-(\d{2})/)
  if (!match) return '채용시 마감'
  const date = `${Number(match[1])}/${Number(match[2])}`
  if (result.expired) return `마감 ${date} (종료)`
  if (result.daysUntilDeadline === null) return `마감 ${date}`
  return `마감 ${date} (${result.daysUntilDeadline === 0 ? 'D-day' : `D-${result.daysUntilDeadline}`})`
}

// 보유하지 않은 기술이 이 개수를 넘으면 앞의 일부만 보여주고 나머지는 "외 N개 더 보기"로 접는다.
const MISSING_SKILLS_VISIBLE_COUNT = 3

// 우대 점수 분모의 상한. 서버의 SkillScoreCalculator.PREFERRED_SCORE_CAP과 같은 값이어야 한다.
const PREFERRED_SCORE_CAP = 5

function JobCard({
  result,
  rank,
  onToggleApplied,
  isApplyPending = false,
  applyError,
  scoreSecondary = false,
  hideDeadline = false,
  hideFailedReasons = false,
}: JobCardProps) {
  const [isMissingExpanded, setIsMissingExpanded] = useState(false)

  const scoreItems: ScoreItem[] = [
    {
      label: '기술',
      name: '필수 기술',
      value: result.skillScore,
      excluded: result.skillExcluded,
      detail: `필수 기술 ${result.requiredSkillCount}개 중 ${result.matchedSkillCount}개 보유`,
    },
    {
      label: '경험',
      name: '프로젝트 경험',
      value: result.experienceScore,
      excluded: result.experienceExcluded,
      detail: `한 프로젝트에서 필수 기술 ${result.experienceSkillCount}개 중 ${result.experienceMatchedCount}개 사용`,
    },
    {
      label: '우대',
      name: '우대사항',
      value: result.preferenceScore,
      excluded: result.preferenceExcluded,
      detail: `우대 ${result.preferredSkillCount}개 중 ${result.preferredMatchedCount}개 보유`,
      // 상한을 넘는 공고는 "18개 중 7개 보유"인데 100점처럼 보일 수 있어 이유를 적는다.
      // 보유만 한 기술은 60점이라 5개를 보유해도 만점이 아닐 수 있으므로 "프로젝트에서 쓴"이라고 쓴다.
      hint:
        result.preferredSkillCount > PREFERRED_SCORE_CAP
          ? `프로젝트에서 쓴 우대 기술이 ${PREFERRED_SCORE_CAP}개 이상이면 만점`
          : undefined,
    },
    { label: '자격증', name: '자격증', value: result.certificateScore, excluded: result.certificateExcluded },
  ]
  const evaluatedItems = scoreItems.filter((item) => !item.excluded)
  const excludedItems = scoreItems.filter((item) => item.excluded)

  const isUnfit = result.verdict === 'UNFIT'
  const isInsufficientInfo = result.verdict === 'INSUFFICIENT_INFO'
  // 총점에 반영되지 않는(UNFIT) 또는 비교할 정보 자체가 부족한(INSUFFICIENT_INFO) 경우, 세부 점수는 참고용임을 표시한다.
  const isReferenceOnly = isUnfit || isInsufficientInfo
  // 필수 기술 미확인: 우대사항·자격증만으로 총점이 계산되어 다른 공고 점수와 기준이 다르다. 목록의 묶음과 같은 서버 값을 쓴다.
  // 추출이 필수 기술을 놓쳤을 수도 있으므로 "없다"고 쓰지 않는다.
  const isScopeLimited = result.limitedComparison
  const scopeLimitedHint = result.preferenceExcluded
    ? '기술 조건을 찾지 못해 자격증만 비교했어요. 원문의 자격요건을 확인하세요.'
    : '필수 기술을 찾지 못해 우대 조건으로 비교했어요. 원문의 자격요건을 확인하세요.'
  const evaluatedScopeLabel = `${evaluatedItems.map((item) => item.label).join('·')}만 평가`

  const hiddenMissingCount = result.missingSkills.length - MISSING_SKILLS_VISIBLE_COUNT
  const shouldCollapseMissing = result.missingSkills.length > MISSING_SKILLS_VISIBLE_COUNT
  const visibleMissingSkills =
    shouldCollapseMissing && !isMissingExpanded
      ? result.missingSkills.slice(0, MISSING_SKILLS_VISIBLE_COUNT)
      : result.missingSkills

  return (
    <article className={`job-card ${isReferenceOnly ? 'job-card-unfit' : ''}`}>
      <header className="job-card-header">
        {rank !== undefined && <span className="job-card-rank">{rank}</span>}
        <div className="job-card-heading">
          <p className="job-card-company">{result.companyName}</p>
          <h3 className="job-card-title">{result.title}</h3>
          {!hideDeadline && (
            <p className={`job-card-deadline ${result.deadlineImminent ? 'job-card-deadline-imminent' : ''}`}>
              {formatDeadline(result)}
            </p>
          )}
        </div>
        <div className="job-card-side">
          <span
            className={`badge ${isUnfit ? 'badge-unfit' : isInsufficientInfo ? 'badge-insufficient' : 'badge-fit'}`}
          >
            {isInsufficientInfo ? '정보 부족' : result.verdict}
          </span>
          {onToggleApplied && (
            <label className="applied-checkbox">
              <input
                type="checkbox"
                checked={result.applied}
                disabled={isApplyPending}
                onChange={(event) => onToggleApplied(event.target.checked)}
              />
              지원 완료
            </label>
          )}
        </div>
      </header>

      {applyError && (
        <p className="applied-error" role="alert">
          {applyError}
        </p>
      )}

      {isUnfit && !hideFailedReasons && result.failedReasons.length > 0 && (
        <ul className="failed-reasons" aria-label="지원 불가 사유">
          {result.failedReasons.map((reason, i) => (
            <li key={i}>{reason}</li>
          ))}
        </ul>
      )}

      {!hideDeadline && result.deadlineImminent && <div className="deadline-imminent-notice">마감이 임박한 공고입니다</div>}

      {result.notices.map((notice, i) => (
        <div key={i} className="job-notice">
          {notice}
        </div>
      ))}

      {/* UNFIT은 종합 점수가 계산되지 않으므로(항상 0) 영역 자체를 숨긴다.
          INSUFFICIENT_INFO도 0점이지만 0점짜리 공고로 오해하지 않도록 숫자 대신 "-"를 보여준다. */}
      {!isUnfit && (
        <div
          className={`job-card-total ${isScopeLimited ? 'job-card-total-partial' : ''} ${scoreSecondary ? 'job-card-total-secondary' : ''}`}
        >
          <span className="job-card-total-label">
            종합 점수
            {isScopeLimited && <span className="score-partial-badge">필수 기술 미확인</span>}
          </span>
          {isInsufficientInfo ? (
            <strong className="job-card-total-empty" aria-label="종합 점수 없음">
              -
            </strong>
          ) : (
            <strong>
              {result.totalScore.toFixed(1)}
              {isScopeLimited && <span className="job-card-total-scope"> · {evaluatedScopeLabel}</span>}
            </strong>
          )}
        </div>
      )}
      {isScopeLimited && <p className="scope-limited-hint">{scopeLimitedHint}</p>}

      <div>
        {/* 평가된 항목이 없으면(정보 부족) 비어 있는 세부 점수 영역과 "참고용" 배지 대신 한 줄 안내만 보여준다. */}
        {evaluatedItems.length > 0 ? (
          <div className="job-card-scores-header">
            <span className="job-card-scores-title">세부 점수</span>
            {isReferenceOnly && <span className="score-reference-label">참고용</span>}
            {result.thinRequired && (
              <span className="score-reference-label">필수 요건이 적어 우대 비중을 높여 계산했어요</span>
            )}
          </div>
        ) : (
          <p className="score-empty-notice">공고에 평가할 요건 정보가 부족해요. 원문에서 직접 확인하세요.</p>
        )}
        {evaluatedItems.length > 0 && (
          <ul className={`job-card-scores ${isReferenceOnly ? 'job-card-scores-unfit' : ''}`}>
            {evaluatedItems.map((item) => (
              <li key={item.label} className="score-item">
                <span className="score-item-label">{item.label}</span>
                <span className="score-item-value">{item.value.toFixed(1)}</span>
                {item.detail && (
                  <span className="score-item-detail">
                    {item.detail}
                    {item.hint && <span className="score-item-hint">{item.hint}</span>}
                  </span>
                )}
              </li>
            ))}
          </ul>
        )}
        {excludedItems.length > 0 && (
          <p className="score-excluded-line">평가 제외: {excludedItems.map((item) => item.label).join(', ')}</p>
        )}
      </div>

      {result.matchedSkills.length > 0 && (
        <div className="reasoning-block">
          <h4 className="reasoning-title reasoning-title-positive">적합한 점</h4>
          <ul className="matched-skills">
            {result.matchedSkills.map((matched, i) => (
              <li key={i} className="matched-skill">
                <span className="matched-skill-name">{matched.skill}</span>
                {matched.projectNames.map((projectName) => (
                  <span key={projectName} className="project-tag">
                    {projectName}
                  </span>
                ))}
              </li>
            ))}
          </ul>
        </div>
      )}

      {result.missingSkills.length > 0 && (
        <div className="reasoning-block">
          <h4 className="reasoning-title reasoning-title-negative">보유하지 않은 기술</h4>
          <ul>
            {visibleMissingSkills.map((skill, i) => (
              <li key={i}>{skill}</li>
            ))}
          </ul>
          {shouldCollapseMissing && (
            <button
              type="button"
              className="missing-skills-toggle"
              onClick={() => setIsMissingExpanded((prev) => !prev)}
              aria-expanded={isMissingExpanded}
            >
              {isMissingExpanded ? '접기' : `외 ${hiddenMissingCount}개 더 보기`}
            </button>
          )}
        </div>
      )}

      <a className="job-card-link" href={result.originalUrl} target="_blank" rel="noreferrer">
        원문 보기 →
      </a>
    </article>
  )
}

export default JobCard
