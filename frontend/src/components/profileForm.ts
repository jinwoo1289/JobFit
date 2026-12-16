import type { CareerLevel, EmploymentType, UserProfile, UserProfileUpdateRequest } from '../types'

// 프로필 입력 폼의 값 구조와 변환·검증 규칙. 서버에 저장하는 ProfileEditor와 브라우저에만 보관하는 즉석 평가가 함께 쓴다.

// 서버 JobCategory 기준 프리셋. 공고의 IT 통합 채용 판정이 희망 직무 문자열의 키워드("개발자"·"엔지니어" 등)로
// 개발 계열 여부를 보므로, 프리셋은 모두 그 키워드를 포함하게 둔다. 그 밖의 값은 직접 입력한다.
export const JOB_PRESETS = [
  '백엔드 개발자',
  '프론트엔드 개발자',
  '풀스택 개발자',
  '모바일 개발자',
  '데이터 엔지니어',
  'AI/ML 엔지니어',
  'DevOps 엔지니어',
  'QA 엔지니어',
]
export const CUSTOM_JOB = '__custom__'

export const CAREER_LEVEL_LABELS: Record<CareerLevel, string> = {
  NEW_GRADUATE: '신입',
  EXPERIENCED: '경력',
}

export const EMPLOYMENT_TYPE_LABELS: Record<EmploymentType, string> = {
  FULL_TIME: '정규직',
  CONTRACT: '계약직',
  INTERN: '인턴',
  FREELANCE: '프리랜서',
}

export const EMPLOYMENT_TYPES = Object.keys(EMPLOYMENT_TYPE_LABELS) as EmploymentType[]

export interface ProjectRow {
  key: number
  projectName: string
  description: string
  techStack: string[]
}

export interface CertificateRow {
  key: number
  certificateName: string
  grade: string
  acquiredAt: string
}

export interface ProfileForm {
  desiredJob: string
  careerLevel: CareerLevel
  yearsOfExperience: string
  desiredLocation: string
  employmentTypes: EmploymentType[]
  skills: string[]
  projects: ProjectRow[]
  certificates: CertificateRow[]
}

let nextRowKey = 1

export function newRowKey(): number {
  return nextRowKey++
}

export function toForm(profile: UserProfile): ProfileForm {
  return {
    desiredJob: profile.desiredJob,
    careerLevel: profile.careerLevel,
    yearsOfExperience: profile.yearsOfExperience === null ? '' : String(profile.yearsOfExperience),
    desiredLocation: profile.desiredLocation ?? '',
    employmentTypes: profile.employmentTypes,
    skills: profile.skills.map((skill) => skill.skillName),
    projects: profile.projects.map((project) => ({
      key: newRowKey(),
      projectName: project.projectName,
      description: project.description ?? '',
      techStack: project.techStack,
    })),
    certificates: profile.certificates.map((certificate) => ({
      key: newRowKey(),
      certificateName: certificate.certificateName,
      grade: certificate.grade ?? '',
      acquiredAt: certificate.acquiredAt ?? '',
    })),
  }
}

export function toRequest(form: ProfileForm): UserProfileUpdateRequest {
  const blankToNull = (value: string) => (value.trim() === '' ? null : value.trim())
  return {
    desiredJob: form.desiredJob.trim(),
    careerLevel: form.careerLevel,
    yearsOfExperience: form.yearsOfExperience === '' ? null : Number(form.yearsOfExperience),
    desiredLocation: blankToNull(form.desiredLocation),
    // 선택 순서와 무관하게 같은 값이면 같은 요청이 되도록(변경 감지용) 선언 순서로 정렬한다.
    employmentTypes: EMPLOYMENT_TYPES.filter((type) => form.employmentTypes.includes(type)),
    skills: form.skills,
    projects: form.projects.map((project) => ({
      projectName: project.projectName.trim(),
      description: blankToNull(project.description),
      techStack: project.techStack,
    })),
    certificates: form.certificates.map((certificate) => ({
      certificateName: certificate.certificateName.trim(),
      grade: blankToNull(certificate.grade),
      acquiredAt: blankToNull(certificate.acquiredAt),
    })),
  }
}

export function validate(form: ProfileForm): string[] {
  const problems: string[] = []
  if (form.desiredJob.trim() === '') problems.push('희망 직무를 입력하세요.')
  if (form.yearsOfExperience !== '') {
    const years = Number(form.yearsOfExperience)
    if (!Number.isInteger(years) || years < 0) problems.push('경력 연차는 0 이상의 정수여야 합니다.')
  }
  if (form.skills.length === 0) problems.push('보유 기술을 1개 이상 입력하세요.')
  if (form.projects.some((project) => project.projectName.trim() === '')) problems.push('프로젝트 이름을 입력하세요.')
  if (form.certificates.some((certificate) => certificate.certificateName.trim() === '')) {
    problems.push('자격증·어학 이름을 입력하세요.')
  }
  return problems
}
