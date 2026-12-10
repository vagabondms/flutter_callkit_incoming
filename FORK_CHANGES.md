# Fork changes

원본(upstream) flutter_callkit_incoming 위에 이 포크가 얹은 변경 목록이다. 원본을 새 버전으로 병합할 때
각 항목의 원본 파일 변경을 다시 적용하고 "병합 후 확인"을 점검한다. 원본 파일에서 바꾼 줄에는
항목별 표식 주석(예: `// WSD-342 fork`)을 달았으니 `grep -rn "WSD-342 fork"`로 찾는다.

## WSD-342: Android 활성 통화 목록 암호화 저장

활성 통화 목록(`ACTIVE_CALLS`, 앱이 넘긴 `extra`의 통화·미디어 토큰 포함)을 SharedPreferences에 평문 대신
Android Keystore AES-GCM으로 암호화해 저장한다. 구버전 평문은 첫 읽기에 암호문으로 바꾸고, 복호화 실패 시 지우고 빈 목록으로 처리한다.

원본 파일 변경 (`// WSD-342 fork` 표식, 한 줄 치환만)

- `android/src/main/kotlin/com/hiennv/flutter_callkit_incoming/SharedPreferencesUtils.kt`
  - `addCall`, `removeCall`: `putString(context, "ACTIVE_CALLS", …)` → `writeActiveCallsJson(context, …)`
  - `removeAllCalls`: `putString(…"[]")` + `remove(…)` 두 줄 → `clearActiveCalls(context)`
  - `getDataActiveCallsForFlutter`, `readActiveCalls`: `getString(context, "ACTIVE_CALLS", …)` → `readActiveCallsJson(context)`, 파싱 실패 시 `putString(…"[]")` → `writeActiveCallsJson(context, "[]")`
- `android/build.gradle`: `test.java.srcDirs += 'src/test/kotlin'`, `testImplementation 'junit:junit:4.13.2'` (단위 테스트용)

새 파일

- `android/src/main/kotlin/com/hiennv/flutter_callkit_incoming/ActiveCallsPersistence.kt`: SharedPreferences 연결·store 생성, `readActiveCallsJson`/`writeActiveCallsJson`/`clearActiveCalls`
- `android/src/main/kotlin/com/hiennv/flutter_callkit_incoming/ActiveCallsStore.kt`: 암호문 형식(`enc:v1:`), 평문 이관, 복호화 실패 처리
- `android/src/main/kotlin/com/hiennv/flutter_callkit_incoming/KeystoreActiveCallsCipher.kt`: Keystore AES-256-GCM 키(사용자 인증 불요)
- `android/src/test/kotlin/com/hiennv/flutter_callkit_incoming/ActiveCallsStoreTest.kt`

원본 병합 후 확인

- `ACTIVE_CALLS`를 `getString`/`putString`/`remove`로 직접 읽거나 쓰는 코드가 새로 생기지 않았는지 (`grep -rn ACTIVE_CALLS android/src/main`): 있으면 위 함수로 바꾼다.
- 원본의 SharedPreferences 파일 이름(`CALLKIT_PREFERENCES_FILE_NAME`)이 바뀌었으면 `ActiveCallsPersistence.kt`의 같은 상수도 맞춘다.
- `:flutter_callkit_incoming:testDebugUnitTest` 통과, 실기기에서 통화 수신 후 `shared_prefs/flutter_callkit_incoming.xml`의 `ACTIVE_CALLS`가 `enc:v1:`로 시작하는지.
