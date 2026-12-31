export interface Weights {
  skillWeight: number
  experienceWeight: number
  preferenceWeight: number
  certificateWeight: number
}

export type EvaluationVerdict = 'FIT' | 'UNFIT' | 'INSUFFICIENT_INFO'

export interface EvaluationReasoning {
  matchedPoints: string[]
  gapPoints: string[]
  checkPoints: string[]
}

export interface MatchedSkill {
  skill: string
  // 이 기술을 사용한 지원자 프로젝트명. 없으면 보유 기술 목록에만 있는 경우.
  projectNames: string[]
}

export interface EvaluationResponse {
  jobPostingId: number
  companyName: string
  title: string
  originalUrl: string
  totalScore: number
  skillScore: number
  skillExcluded: boolean
  experienceScore: number
  experienceExcluded: boolean
  preferenceScore: number
  preferenceExcluded: boolean
  certificateScore: number
  certificateExcluded: boolean
  verdict: EvaluationVerdict
  failedReasons: string[]
  // 판정과 별개로 보여줄 안내 문구 (예: IT 통합 채용 공고의 직무 범위 확인 안내)
  notices: string[]
  reasoning: EvaluationReasoning
  // 마감일이 지난 공고 여부. failedReasons 문자열 대신 이 값으로 마감 공고를 분리한다.
  expired: boolean
  // 기술 점수 기준: 필수 기술 requiredSkillCount개 중 matchedSkillCount개 보유
  requiredSkillCount: number
  matchedSkillCount: number
  // 경험 점수 기준: 필수 기술(중복 제거) experienceSkillCount개 중, 가장 많이 겹치는 프로젝트 하나에서 사용한 개수
  experienceSkillCount: number
  experienceMatchedCount: number
  matchedSkills: MatchedSkill[]
  missingSkills: string[]
  // 우대 점수 근거: 우대 기술 preferredSkillCount개 중 preferredMatchedCount개 보유 (점수 분모 상한과 무관한 실제 개수)
  preferredSkillCount: number
  preferredMatchedCount: number
  // 필수 요건이 적어 기술·경험 가중치 일부를 우대로 옮겨 총점을 계산한 공고
  thinRequired: boolean
  // 필수 기술을 찾지 못해 우대·자격증만으로 비교한 적합 공고. "필수 기술 미확인" 묶음으로 나눈다.
  limitedComparison: boolean
  // 지원 완료 체크 여부와 체크 시각(서버 로컬 시각 ISO 문자열, 미체크면 null)
  applied: boolean
  appliedAt: string | null
  // 마감 일시(서버 로컬 시각 ISO 문자열). 상시·채용시 마감 등 마감일이 없으면 null.
  expirationAt: string | null
  closeType: 'FIXED_DATE' | 'UNTIL_HIRED' | 'ALWAYS_OPEN' | 'OCCASIONAL' | null
  // 서버 Clock 기준 마감일까지 남은 날 수(오늘 마감이면 0). 마감일이 없거나 이미 지났으면 null.
  daysUntilDeadline: number | null
  // 마감 3일 이내(당일 포함)인 진행 중 공고
  deadlineImminent: boolean
}

export interface JobApplicationResponse {
  jobPostingId: number
  appliedAt: string
}

export type CareerLevel = 'NEW_GRADUATE' | 'EXPERIENCED'

// 희망 고용형태는 복수 선택이며, 빈 배열이면 무관으로 평가한다.
export type EmploymentType = 'FULL_TIME' | 'CONTRACT' | 'INTERN' | 'FREELANCE'

export interface UserProject {
  projectName: string
  description: string | null
  techStack: string[]
}

export interface UserCertificate {
  certificateName: string
  grade: string | null
  // yyyy-MM-dd
  acquiredAt: string | null
}

export interface UserProfile {
  id: number
  desiredJob: string
  careerLevel: CareerLevel
  yearsOfExperience: number | null
  desiredLocation: string | null
  employmentTypes: EmploymentType[]
  skills: { id: number; skillName: string }[]
  projects: (UserProject & { id: number })[]
  certificates: (UserCertificate & { id: number })[]
  weights: Weights & { id: number }
}

// 가중치는 PUT .../weights에서 따로 다루므로 프로필 수정 요청에는 넣지 않는다.
export interface UserProfileUpdateRequest {
  desiredJob: string
  careerLevel: CareerLevel
  yearsOfExperience: number | null
  desiredLocation: string | null
  employmentTypes: EmploymentType[]
  skills: string[]
  projects: UserProject[]
  certificates: UserCertificate[]
}

export interface ProfileSettings {
  editEnabled: boolean
}

// 즉석 평가 요청. 공고 본문은 요건 추출을 위해 OpenAI로 전송되며 서버에 저장되지 않는다.
export interface InstantEvaluationRequest {
  originalUrl: string
  companyName: string | null
  title: string | null
  // 공고에 적힌 경력 조건(예: "신입", "경력 3년 이상"). AI 추출이 실패하면 이 값으로만 경력 조건을 판정한다.
  experienceLevel: string | null
  description: string
  profile: UserProfileUpdateRequest
  weights: Weights
}

export type ExtractionFailureReason = 'TIMEOUT' | 'LLM_ERROR'

// 즉석 평가 결과는 저장된 공고가 아니라 jobPostingId가 없다.
export type InstantEvaluationResult = Omit<EvaluationResponse, 'jobPostingId'> & { jobPostingId: null }

export interface InstantEvaluationResponse {
  evaluation: InstantEvaluationResult
  // AI 추출이 실패해 정규식 fallback(경력 조건 입력값 기준)으로 판정했는지
  extractionFallback: boolean
  fallbackReason: ExtractionFailureReason | null
}
