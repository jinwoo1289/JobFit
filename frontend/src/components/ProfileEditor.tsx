import { useEffect, useState } from 'react'
import { ApiError, getProfile, getProfileSettings, updateProfile } from '../api'
import ProfileFields from './ProfileFields'
import { toForm, toRequest, validate, type ProfileForm } from './profileForm'

interface ProfileEditorProps {
  userProfileId: number
  onSaved: () => void
}

function ProfileEditor({ userProfileId, onSaved }: ProfileEditorProps) {
  const [form, setForm] = useState<ProfileForm | null>(null)
  // 마지막으로 불러온(저장된) 값. 변경이 없으면 저장 버튼을 비활성화하는 데 쓴다.
  const [savedSnapshot, setSavedSnapshot] = useState('')
  const [editEnabled, setEditEnabled] = useState(false)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [isSaving, setIsSaving] = useState(false)
  const [saveError, setSaveError] = useState<string | null>(null)
  const [isSaved, setIsSaved] = useState(false)

  useEffect(() => {
    let cancelled = false
    Promise.all([getProfile(userProfileId), getProfileSettings()])
      .then(([profile, settings]) => {
        if (cancelled) return
        const loaded = toForm(profile)
        setSavedSnapshot(JSON.stringify(toRequest(loaded)))
        setForm(loaded)
        setEditEnabled(settings.editEnabled)
      })
      .catch((err: unknown) => {
        if (!cancelled) setLoadError(err instanceof Error ? err.message : '프로필을 불러오지 못했습니다.')
      })
    return () => {
      cancelled = true
    }
  }, [userProfileId])

  if (loadError) {
    return <div className="config-error" role="alert">{loadError}</div>
  }
  if (form === null) {
    return <p className="results-empty">프로필을 불러오는 중...</p>
  }

  const problems = validate(form)
  const isDirty = JSON.stringify(toRequest(form)) !== savedSnapshot
  const readOnly = !editEnabled

  function update(patch: Partial<ProfileForm>) {
    setForm((prev) => (prev === null ? prev : { ...prev, ...patch }))
    setIsSaved(false)
  }

  async function handleSave() {
    if (form === null || isSaving || problems.length > 0) return
    setIsSaving(true)
    setSaveError(null)
    try {
      const saved = await updateProfile(userProfileId, toRequest(form))
      const savedForm = toForm(saved)
      setSavedSnapshot(JSON.stringify(toRequest(savedForm)))
      setForm(savedForm)
      setIsSaved(true)
      onSaved()
    } catch (err) {
      if (err instanceof ApiError && err.status === 403) setEditEnabled(false)
      const fieldDetail =
        err instanceof ApiError && err.fieldErrors.length > 0
          ? ' — ' + err.fieldErrors.map((e) => `${e.field}: ${e.reason}`).join(', ')
          : ''
      setSaveError((err instanceof Error ? err.message : '저장 중 오류가 발생했습니다.') + fieldDetail)
    } finally {
      setIsSaving(false)
    }
  }

  return (
    <div className="profile-editor">
      {readOnly && (
        <div className="profile-readonly-notice" role="status">
          이 환경에서는 프로필을 수정할 수 없습니다. 읽기 전용으로 표시합니다.
        </div>
      )}

      {/* disabled fieldset이 하위 입력을 한꺼번에 막아 읽기 전용 화면이 된다. */}
      <fieldset className="profile-fieldset" disabled={readOnly || isSaving}>
        <ProfileFields
          form={form}
          onChange={update}
          readOnly={readOnly}
          disabled={readOnly || isSaving}
          preferenceHint="평가 가중치는 평가 탭에서 조정합니다."
        />
      </fieldset>

      {!readOnly && (
        <div className="evaluate-bar">
          <button
            className="evaluate-button"
            onClick={handleSave}
            disabled={isSaving || !isDirty || problems.length > 0}
          >
            {isSaving ? (
              <>
                <span className="button-spinner" />
                저장 중...
              </>
            ) : (
              '저장'
            )}
          </button>
          {isDirty && problems.length > 0 && <span className="evaluate-warning">{problems[0]}</span>}
          {saveError && <span className="evaluate-error">{saveError}</span>}
        </div>
      )}

      {isSaved && (
        <div className="profile-saved-notice" role="status">
          프로필을 저장했습니다. 평가 결과에는 아직 반영되지 않았으며, 평가 탭에서 재평가하면 반영됩니다.
          <br />
          재평가 시 바뀐 프로필로 근거를 다시 만들기 때문에 근거 생성 LLM 호출이 공고 수만큼 발생할 수 있습니다.
        </div>
      )}
    </div>
  )
}

export default ProfileEditor
