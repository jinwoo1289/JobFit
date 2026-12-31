import { useEffect, useRef, useState } from 'react'
import { ApiError, evaluateInstant } from '../api'
import type { InstantEvaluationResponse, Weights } from '../types'
import JobCard from './JobCard'
import ProfileFields from './ProfileFields'
import WeightSliders from './WeightSliders'
import { newRowKey, toRequest, validate, type ProfileForm } from './profileForm'

// 서버 InstantEvaluationRequest의 본문 최대 길이와 같은 값
const MAX_DESCRIPTION_LENGTH = 10_000
// 추출 LLM 1회(read 타임아웃 30초) + 서버 처리 여유. 넘으면 브라우저에서 기다리기를 멈춘다.
const REQUEST_TIMEOUT_MS = 40_000
// 프로필·가중치만 브라우저에 보관한다. 공고 본문은 저장하지 않는다(새로고침하면 사라짐).
const STORAGE_KEY = 'jobfit-instant-profile'

const DEFAULT_WEIGHTS: Weights = {
  skillWeight: 40,
  experienceWeight: 30,
  preferenceWeight: 20,
  certificateWeight: 10,
}

const EMPTY_PROFILE: ProfileForm = {
  desiredJob: '백엔드 개발자',
  careerLevel: 'NEW_GRADUATE',
  yearsOfExperience: '',
  desiredLocation: '',
  employmentTypes: [],
  skills: [],
  projects: [],
  certificates: [],
}

interface StoredProfile {
  form: ProfileForm
  weights: Weights
}

function loadStoredProfile(): StoredProfile {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (raw) {
      const stored = JSON.parse(raw) as StoredProfile
      // 행 key는 화면 렌더링용이라 저장값을 믿지 않고 다시 매긴다.
      return {
        form: {
          ...EMPTY_PROFILE,
          ...stored.form,
          projects: (stored.form.projects ?? []).map((project) => ({ ...project, key: newRowKey() })),
          certificates: (stored.form.certificates ?? []).map((certificate) => ({ ...certificate, key: newRowKey() })),
        },
        weights: { ...DEFAULT_WEIGHTS, ...stored.weights },
      }
    }
  } catch {
    // 깨진 저장값은 무시하고 빈 프로필로 시작한다.
  }
  return { form: EMPTY_PROFILE, weights: DEFAULT_WEIGHTS }
}

interface PostingForm {
  originalUrl: string
  companyName: string
  title: string
  experienceLevel: string
  description: string
}

const EMPTY_POSTING: PostingForm = { originalUrl: '', companyName: '', title: '', experienceLevel: '', description: '' }

function validatePosting(posting: PostingForm): string[] {
  const problems: string[] = []
  if (!/^https?:\/\/\S+$/.test(posting.originalUrl.trim())) problems.push('공고 링크를 http:// 또는 https://로 시작하게 입력하세요.')
  if (posting.description.trim() === '') problems.push('공고 본문을 붙여 넣으세요.')
  if (posting.description.length > MAX_DESCRIPTION_LENGTH) {
    problems.push(`공고 본문은 ${MAX_DESCRIPTION_LENGTH.toLocaleString()}자 이하여야 합니다.`)
  }
  return problems
}

const blankToNull = (value: string) => (value.trim() === '' ? null : value.trim())

interface ResultState {
  response: InstantEvaluationResponse
  // 이 결과를 만들 때 경력 조건을 입력했는지. fallback 안내 문구가 달라진다.
  hadExperienceLevel: boolean
}

function FallbackNotice({ result }: { result: ResultState }) {
  const { fallbackReason } = result.response
  const cause =
    fallbackReason === 'TIMEOUT'
      ? 'AI 응답 시간이 초과돼 요건 추출을 중단했어요.'
      : 'AI 오류로 요건을 추출하지 못했어요.'
  return (
    <div className="instant-fallback-notice" role="status">
      <strong>
        {result.hadExperienceLevel
          ? 'AI 추출에 실패해 경력 조건만 판정했어요.'
          : 'AI 추출에 실패해 필수 조건을 판정하지 못했어요.'}
      </strong>
      <span>
        {fallbackReason === 'TIMEOUT' ? '[시간 초과] ' : '[AI 오류] '}
        {cause} 기술·우대 조건은 원문에서 직접 확인하세요. 다시 시도하면 결과가 달라질 수 있어요(하루 횟수에 포함돼요).
      </span>
    </div>
  )
}

const VERDICT_HEADLINES = {
  FIT: { title: '지원 조건을 충족해요', tone: 'fit' },
  UNFIT: { title: '지원 조건을 충족하지 않아요', tone: 'unfit' },
  INSUFFICIENT_INFO: { title: '판단할 정보가 부족해요', tone: 'insufficient' },
} as const

// 필수 기술을 확인하지 못한 공고는 기술 조건까지 충족한 것처럼 읽히지 않도록, 실제로 확인한 조건만 적는다.
const LIMITED_COMPARISON_TITLE = '고용형태·경력·직무 조건은 맞아요'

function InstantEvaluation() {
  const [posting, setPosting] = useState<PostingForm>(EMPTY_POSTING)
  const [stored] = useState(loadStoredProfile)
  const [profile, setProfile] = useState<ProfileForm>(stored.form)
  const [weights, setWeights] = useState<Weights>(stored.weights)
  // 처음 열 때만 정한다. 입력 중 보유 기술이 생겼다고 접히면 안 되므로 이후에는 사용자가 여닫는다.
  const [isProfileInitiallyOpen] = useState(() => stored.form.skills.length === 0)
  const [isLoading, setIsLoading] = useState(false)
  const [elapsedSeconds, setElapsedSeconds] = useState(0)
  const [error, setError] = useState<string | null>(null)
  const [result, setResult] = useState<ResultState | null>(null)
  const abortRef = useRef<AbortController | null>(null)
  const resultRef = useRef<HTMLElement | null>(null)

  useEffect(() => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ form: profile, weights } satisfies StoredProfile))
  }, [profile, weights])

  // 화면을 떠나면 진행 중인 요청을 기다리지 않는다.
  useEffect(() => () => abortRef.current?.abort(), [])

  useEffect(() => {
    if (!isLoading) return
    const startedAt = Date.now()
    const timer = setInterval(() => setElapsedSeconds(Math.floor((Date.now() - startedAt) / 1000)), 1000)
    return () => clearInterval(timer)
  }, [isLoading])

  useEffect(() => {
    if (result) resultRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }, [result])

  const totalWeight = weights.skillWeight + weights.experienceWeight + weights.preferenceWeight + weights.certificateWeight
  const problems = [
    ...validatePosting(posting),
    ...validate(profile),
    ...(totalWeight === 100 ? [] : ['가중치 합계가 100이 되어야 합니다.']),
  ]
  const descriptionLength = posting.description.length
  const isProfileEmpty = profile.skills.length === 0

  function updatePosting(patch: Partial<PostingForm>) {
    setPosting((prev) => ({ ...prev, ...patch }))
  }

  async function handleSubmit() {
    if (isLoading || problems.length > 0) return
    const controller = new AbortController()
    abortRef.current = controller
    const timeout = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS)
    const hadExperienceLevel = blankToNull(posting.experienceLevel) !== null
    setElapsedSeconds(0)
    setIsLoading(true)
    setError(null)
    setResult(null)
    try {
      const response = await evaluateInstant(
        {
          originalUrl: posting.originalUrl.trim(),
          companyName: blankToNull(posting.companyName),
          title: blankToNull(posting.title),
          experienceLevel: blankToNull(posting.experienceLevel),
          description: posting.description,
          profile: toRequest(profile),
          weights,
        },
        controller.signal,
      )
      setResult({ response, hadExperienceLevel })
    } catch (err) {
      setError(describeError(err))
    } finally {
      clearTimeout(timeout)
      setIsLoading(false)
    }
  }

  const headline = result ? VERDICT_HEADLINES[result.response.evaluation.verdict] : null
  const isLimitedComparison = result?.response.evaluation.limitedComparison ?? false

  return (
    <div className="instant-evaluation">
      <section className="instant-section">
        <div className="instant-section-header">
          <h2>공고</h2>
          <p>지원하려는 공고의 링크와 본문을 붙여 넣으세요.</p>
        </div>
        <fieldset className="instant-fieldset" disabled={isLoading}>
          <label className="instant-field">
            <span className="instant-label">
              공고 링크 <em className="instant-required">필수</em>
            </span>
            <input
              type="url"
              value={posting.originalUrl}
              onChange={(event) => updatePosting({ originalUrl: event.target.value })}
              placeholder="https://"
            />
          </label>
          <div className="instant-grid">
            <label className="instant-field">
              <span className="instant-label">회사명</span>
              <input
                value={posting.companyName}
                onChange={(event) => updatePosting({ companyName: event.target.value })}
                placeholder="선택"
              />
            </label>
            <label className="instant-field">
              <span className="instant-label">공고 제목</span>
              <input
                value={posting.title}
                onChange={(event) => updatePosting({ title: event.target.value })}
                placeholder="선택"
              />
            </label>
            <label className="instant-field">
              <span className="instant-label">경력 조건</span>
              <input
                value={posting.experienceLevel}
                onChange={(event) => updatePosting({ experienceLevel: event.target.value })}
                placeholder="예: 신입, 경력 3년 이상"
              />
              <span className="instant-field-note">AI 추출이 실패하면 이 값으로만 경력 조건을 판정해요.</span>
            </label>
          </div>
          <label className="instant-field">
            <span className="instant-label">
              공고 본문 <em className="instant-required">필수</em>
              <span
                className={`instant-counter ${descriptionLength > MAX_DESCRIPTION_LENGTH ? 'instant-counter-over' : ''}`}
              >
                {descriptionLength.toLocaleString()} / {MAX_DESCRIPTION_LENGTH.toLocaleString()}자
              </span>
            </span>
            <textarea
              value={posting.description}
              onChange={(event) => updatePosting({ description: event.target.value })}
              placeholder="자격 요건, 우대 사항 등 공고 본문을 그대로 붙여 넣으세요."
              rows={12}
            />
          </label>
          <p className="instant-privacy-notice">
            입력한 공고 본문은 요건 추출을 위해 OpenAI로 전송되며, 서버에 저장하지 않습니다.
          </p>
        </fieldset>
      </section>

      <details className="instant-section instant-profile" open={isProfileInitiallyOpen}>
        <summary className="instant-section-header instant-profile-summary">
          <h2>내 프로필</h2>
          <p>
            {isProfileEmpty
              ? '보유 기술을 1개 이상 입력하세요.'
              : `${profile.desiredJob} · 보유 기술 ${profile.skills.length}개 · 프로젝트 ${profile.projects.length}개`}
          </p>
        </summary>
        <p className="instant-field-note instant-profile-storage">
          프로필과 가중치는 이 브라우저에만 저장되고, 평가할 때 요청에 함께 보내요. 서버에는 저장하지 않아요.
        </p>
        <fieldset className="profile-fieldset instant-profile-fields" disabled={isLoading}>
          <ProfileFields
            form={profile}
            onChange={(patch) => setProfile((prev) => ({ ...prev, ...patch }))}
            readOnly={false}
            disabled={isLoading}
          />
          <WeightSliders weights={weights} onChange={(key, value) => setWeights((prev) => ({ ...prev, [key]: value }))} />
        </fieldset>
      </details>

      <div className="evaluate-bar instant-submit-bar">
        <button className="evaluate-button" onClick={handleSubmit} disabled={isLoading || problems.length > 0}>
          {isLoading ? (
            <>
              <span className="button-spinner" />
              평가 중... {elapsedSeconds}초
            </>
          ) : (
            '바로 평가'
          )}
        </button>
        {!isLoading && problems.length > 0 && <span className="evaluate-warning">{problems[0]}</span>}
        {isLoading && (
          <span className="instant-loading-hint">AI가 공고 요건을 읽는 중이에요. 최대 40초 정도 걸릴 수 있어요.</span>
        )}
      </div>

      {error && (
        <div className="config-error" role="alert">
          {error}
        </div>
      )}

      {result && headline && (
        <section className="instant-result" ref={resultRef} aria-live="polite">
          <div className={`instant-verdict instant-verdict-${headline.tone}`}>
            <span className="instant-verdict-label">판정</span>
            <strong className="instant-verdict-title">
              {isLimitedComparison ? LIMITED_COMPARISON_TITLE : headline.title}
            </strong>
            {result.response.evaluation.verdict === 'UNFIT' && result.response.evaluation.failedReasons.length > 0 && (
              <span className="instant-verdict-reason">{result.response.evaluation.failedReasons.join(' · ')}</span>
            )}
          </div>
          <p className="instant-verdict-note">
            {isLimitedComparison
              ? '판정은 필수 조건(고용형태·경력·직무) 기준이에요.'
              : '판정은 필수 조건(고용형태·경력·직무) 기준이고, 점수는 보유 기술·경험의 일치도예요.'}
          </p>
          {result.response.extractionFallback && <FallbackNotice result={result} />}
          <JobCard
            result={{
              ...result.response.evaluation,
              companyName: result.response.evaluation.companyName || hostnameOf(result.response.evaluation.originalUrl),
              title: result.response.evaluation.title || '직접 입력한 공고',
            }}
            scoreSecondary
            hideDeadline
            hideFailedReasons
          />
        </section>
      )}
    </div>
  )
}

// 회사명을 비웠을 때 카드에 대신 보여 줄 공고 링크의 도메인(예: recruit.kakaobank.com)
function hostnameOf(url: string): string {
  try {
    return new URL(url).hostname
  } catch {
    return url
  }
}

function describeError(err: unknown): string {
  if (err instanceof DOMException && err.name === 'AbortError') {
    return `${REQUEST_TIMEOUT_MS / 1000}초 안에 결과를 받지 못해 기다리기를 멈췄어요. 잠시 후 다시 시도해 주세요. (요청은 서버에서 처리돼 하루 횟수에 포함됐을 수 있어요)`
  }
  if (err instanceof ApiError) {
    if (err.status === 429) return err.serverMessage ?? '오늘 평가 횟수를 모두 사용했어요. 내일 다시 시도해 주세요.'
    if (err.fieldErrors.length > 0) {
      return `${err.message} — ${err.fieldErrors.map((e) => `${e.field}: ${e.reason}`).join(', ')}`
    }
    return err.message
  }
  if (err instanceof TypeError) {
    return '서버에 연결하지 못했어요. 서버가 깨어나는 중일 수 있으니 1분 뒤 다시 시도해 주세요.'
  }
  return err instanceof Error ? err.message : '평가 요청 중 오류가 발생했습니다.'
}

export default InstantEvaluation
