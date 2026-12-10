# Fork changes

upstream(hiennguyen92/flutter_callkit_incoming)에 대한 포크 변경 목록. upstream을 새로 병합할 때 항목별로 다시 확인한다.
원본 파일에서 바뀐 줄에는 작업 키 표식 주석(예: `// WSD-349 fork`)을 단다.

## WSD-349 통화 구성요소 외부 비공개

- 새 파일: `android/src/main/kotlin/com/hiennv/flutter_callkit_incoming/InternalReceivers.kt`
  - `registerInternalReceiver(context, receiver, filter)`: 모든 API 레벨에서 `ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED)`로 등록한다.
- 원본 파일 (각 호출 한 줄을 위 helper로 치환):
  - `CallkitIncomingActivity.kt` `onCreate()`: 수신 화면 종료 수신기 등록
  - `CallkitSoundPlayerManager.kt` `play()`: `ACTION_SCREEN_OFF` 수신기 등록
- 원본 `android/src/main/AndroidManifest.xml`: `CallkitIncomingActivity`, `CallkitIncomingBroadcastReceiver`, `CallkitNotificationService`를
  `exported="false"`로 바꾸고 `<application>` 위에 WSD-349 주석을 단다. `CallkitConnectionService`는 Telecom이 바인딩하므로 공개로 둔다.

upstream 병합 후 다시 확인할 것:

- 두 수신기 등록 줄이 그대로 있는지, upstream이 새로 `registerReceiver`를 추가했는지(`grep -rn registerReceiver android/src`). 새로 생기면 같은 helper로 바꾼다.
- manifest 충돌이 나면 세 구성요소의 `exported="false"`를 유지한다. upstream이 새 activity/receiver/service를 `exported="true"`로 추가했는지도 본다.
- 앱 빌드의 병합 manifest(또는 `aapt dump xmltree`)에서 세 구성요소가 `exported=false`이고 `PERMISSION_CALL`·intent-filter가 남아 있는지.
- 플러그인이 보내는 인텐트가 계속 명시적(`setClassName`/PendingIntent)인지. 암시적 인텐트로 바뀌면 비공개 구성요소에 닿지 않는다.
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
