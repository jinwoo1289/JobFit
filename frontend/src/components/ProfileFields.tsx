import { useState } from 'react'
import type { CareerLevel } from '../types'
import TagInput from './TagInput'
import {
  CAREER_LEVEL_LABELS,
  CUSTOM_JOB,
  EMPLOYMENT_TYPE_LABELS,
  EMPLOYMENT_TYPES,
  JOB_PRESETS,
  newRowKey,
  type CertificateRow,
  type ProfileForm,
  type ProjectRow,
} from './profileForm'

// 프로필 입력 필드. 서버에 저장하는 ProfileEditor와 브라우저에만 보관하는 즉석 평가가 함께 쓴다.

interface ProfileFieldsProps {
  form: ProfileForm
  onChange: (patch: Partial<ProfileForm>) => void
  // 읽기 전용이면 추가·삭제 버튼과 입력 안내를 숨긴다. 입력 자체는 감싸는 fieldset의 disabled로 막는다.
  readOnly: boolean
  // TagInput은 fieldset disabled를 따르지 않아 따로 넘긴다.
  disabled: boolean
  preferenceHint?: string
}

function ProfileFields({ form, onChange: update, readOnly, disabled, preferenceHint }: ProfileFieldsProps) {
  const [isCustomJob, setIsCustomJob] = useState(() => !JOB_PRESETS.includes(form.desiredJob))

  function updateProject(key: number, patch: Partial<ProjectRow>) {
    update({ projects: form.projects.map((project) => (project.key === key ? { ...project, ...patch } : project)) })
  }

  function updateCertificate(key: number, patch: Partial<CertificateRow>) {
    update({
      certificates: form.certificates.map((certificate) =>
        certificate.key === key ? { ...certificate, ...patch } : certificate,
      ),
    })
  }

  return (
    <>
      <section className="profile-section">
        <h2>기본 정보</h2>
        <div className="profile-grid">
          <label className="profile-field">
            <span>희망 직무</span>
            <select
              value={isCustomJob ? CUSTOM_JOB : form.desiredJob}
              onChange={(event) => {
                if (event.target.value === CUSTOM_JOB) {
                  setIsCustomJob(true)
                } else {
                  setIsCustomJob(false)
                  update({ desiredJob: event.target.value })
                }
              }}
            >
              {JOB_PRESETS.map((job) => (
                <option key={job} value={job}>{job}</option>
              ))}
              <option value={CUSTOM_JOB}>직접 입력</option>
            </select>
            {isCustomJob && (
              <input
                value={form.desiredJob}
                onChange={(event) => update({ desiredJob: event.target.value })}
                placeholder="예: 서버 개발자"
                aria-label="희망 직무 직접 입력"
              />
            )}
          </label>
          <div className="profile-field" role="group" aria-labelledby="employment-types-label">
            <span id="employment-types-label">고용형태</span>
            <div className="checkbox-group">
              {EMPLOYMENT_TYPES.map((type) => (
                <label key={type} className="checkbox-option">
                  <input
                    type="checkbox"
                    checked={form.employmentTypes.includes(type)}
                    onChange={(event) =>
                      update({
                        employmentTypes: event.target.checked
                          ? [...form.employmentTypes, type]
                          : form.employmentTypes.filter((t) => t !== type),
                      })
                    }
                  />
                  {EMPLOYMENT_TYPE_LABELS[type]}
                </label>
              ))}
            </div>
            <span className="profile-field-note">
              {form.employmentTypes.length === 0 ? '선택 안 함 = 무관 (모든 공고 통과)' : '선택한 고용형태의 공고만 통과'}
            </span>
          </div>
          <label className="profile-field">
            <span>경력 구분</span>
            <select
              value={form.careerLevel}
              onChange={(event) => update({ careerLevel: event.target.value as CareerLevel })}
            >
              {(Object.keys(CAREER_LEVEL_LABELS) as CareerLevel[]).map((level) => (
                <option key={level} value={level}>{CAREER_LEVEL_LABELS[level]}</option>
              ))}
            </select>
          </label>
          <label className="profile-field">
            <span>경력 연차 (년)</span>
            <input
              type="number"
              min={0}
              step={1}
              value={form.yearsOfExperience}
              onChange={(event) => update({ yearsOfExperience: event.target.value })}
              placeholder="0"
            />
          </label>
        </div>
      </section>

      <section className="profile-section">
        <h2>보유 기술</h2>
        {!readOnly && (
          <p className="profile-hint">Enter 또는 쉼표로 추가합니다. 저장 시 소문자로 통일되고 중복은 제거됩니다.</p>
        )}
        <TagInput
          tags={form.skills}
          onChange={(skills) => update({ skills })}
          placeholder="예: Java, Spring Boot, PostgreSQL"
          disabled={disabled}
          ariaLabel="보유 기술 입력"
        />
      </section>

      <section className="profile-section">
        <h2>자격증·어학</h2>
        {form.certificates.length === 0 && <p className="profile-hint">등록된 자격증·어학이 없습니다.</p>}
        {form.certificates.map((certificate) => (
          <div key={certificate.key} className="profile-row">
            <input
              value={certificate.certificateName}
              onChange={(event) => updateCertificate(certificate.key, { certificateName: event.target.value })}
              placeholder="이름 (예: 정보처리기사, TOEIC)"
              aria-label="자격증·어학 이름"
            />
            <input
              value={certificate.grade}
              onChange={(event) => updateCertificate(certificate.key, { grade: event.target.value })}
              placeholder="등급·점수 (선택)"
              aria-label="등급 또는 점수"
            />
            <input
              type="date"
              value={certificate.acquiredAt}
              onChange={(event) => updateCertificate(certificate.key, { acquiredAt: event.target.value })}
              aria-label="취득일"
            />
            {!readOnly && (
              <button
                type="button"
                className="profile-row-remove"
                onClick={() => update({ certificates: form.certificates.filter((c) => c.key !== certificate.key) })}
              >
                삭제
              </button>
            )}
          </div>
        ))}
        {!readOnly && (
          <button
            type="button"
            className="profile-add-button"
            onClick={() =>
              update({
                certificates: [
                  ...form.certificates,
                  { key: newRowKey(), certificateName: '', grade: '', acquiredAt: '' },
                ],
              })
            }
          >
            + 자격증·어학 추가
          </button>
        )}
      </section>

      <section className="profile-section">
        <h2>프로젝트</h2>
        {form.projects.length === 0 && <p className="profile-hint">등록된 프로젝트가 없습니다.</p>}
        {form.projects.map((project) => (
          <div key={project.key} className="profile-project">
            <div className="profile-project-header">
              <input
                value={project.projectName}
                onChange={(event) => updateProject(project.key, { projectName: event.target.value })}
                placeholder="프로젝트 이름"
                aria-label="프로젝트 이름"
              />
              {!readOnly && (
                <button
                  type="button"
                  className="profile-row-remove"
                  onClick={() => update({ projects: form.projects.filter((p) => p.key !== project.key) })}
                >
                  삭제
                </button>
              )}
            </div>
            <textarea
              value={project.description}
              onChange={(event) => updateProject(project.key, { description: event.target.value })}
              placeholder="설명 (맡은 역할, 해결한 문제 등)"
              rows={3}
              aria-label="프로젝트 설명"
            />
            <TagInput
              tags={project.techStack}
              onChange={(techStack) => updateProject(project.key, { techStack })}
              placeholder="사용 기술 (Enter로 추가)"
              disabled={disabled}
              ariaLabel="프로젝트 사용 기술 입력"
            />
          </div>
        ))}
        {!readOnly && (
          <button
            type="button"
            className="profile-add-button"
            onClick={() =>
              update({
                projects: [...form.projects, { key: newRowKey(), projectName: '', description: '', techStack: [] }],
              })
            }
          >
            + 프로젝트 추가
          </button>
        )}
      </section>

      <section className="profile-section">
        <h2>선호 조건</h2>
        <div className="profile-grid">
          <label className="profile-field">
            <span>희망 근무지</span>
            <input
              value={form.desiredLocation}
              onChange={(event) => update({ desiredLocation: event.target.value })}
              placeholder="예: 서울, 판교"
            />
          </label>
        </div>
        {preferenceHint && <p className="profile-hint">{preferenceHint}</p>}
      </section>
    </>
  )
}

export default ProfileFields
