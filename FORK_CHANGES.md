# Fork changes

upstream(hiennguyen92/flutter_callkit_incoming)에 대한 포크 변경 목록. upstream을 새로 병합할 때 항목별로 다시 확인한다.
원본 파일에서 바뀐 줄에는 작업 키 표식 주석(예: `// WSD-349 fork`)을 단다.

## WSD-349 통화 구성요소 외부 비공개

- 새 파일: `android/src/main/kotlin/com/hiennv/flutter_callkit_incoming/InternalReceivers.kt`
  - `registerInternalReceiver(context, receiver, filter)`: 모든 API 레벨에서 `ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED)`로 등록한다.
- 원본 파일 (각 호출 한 줄을 위 helper로 치환):
  - `CallkitIncomingActivity.kt` `onCreate()`: 수신 화면 종료 수신기 등록
  - `CallkitSoundPlayerManager.kt` `play()`: `ACTION_SCREEN_OFF` 수신기 등록
- 포크 manifest는 바꾸지 않는다. `CallkitIncomingActivity`, `CallkitIncomingBroadcastReceiver`, `CallkitNotificationService`의
  `exported=false`는 앱 manifest(weseeks-app `apps/bellucare/android/app/src/main/AndroidManifest.xml`)에서 `tools:replace="android:exported"`로 덮어쓴다.

upstream 병합 후 다시 확인할 것:

- 두 수신기 등록 줄이 그대로 있는지, upstream이 새로 `registerReceiver`를 추가했는지(`grep -rn registerReceiver android/src`). 새로 생기면 같은 helper로 바꾼다.
- upstream manifest에서 위 세 구성요소의 클래스 이름이 바뀌었는지, 새 activity/receiver/service가 `exported="true"`로 추가됐는지. 바뀌면 앱 manifest 덮어쓰기도 맞춘다.
- 앱 빌드의 병합 manifest(또는 `aapt dump xmltree`)에서 세 구성요소가 `exported=false`이고 `PERMISSION_CALL`·intent-filter가 남아 있는지.
- 플러그인이 보내는 인텐트가 계속 명시적(`setClassName`/PendingIntent)인지. 암시적 인텐트로 바뀌면 비공개 구성요소에 닿지 않는다.
