# v0.4.1 레이더 화면 + 세션 용량 100 MB (대표 지시 12/27, #237 재개, 미배포 후보)

- **화면:** 현황(레이더)·기기 상태(기존 6개 카드)·자세히 탭. 위성은 `GnssStatus`의 실제 방위·고도로 표시하며 위=북쪽입니다(휴대폰 방향 아님). 사용 위성 수는 위성계+번호로 합친 고유 위성 수이고, CSV의 신호 항목 수와 다릅니다. ACTIVE에서만 표시합니다.
- **회전 애니메이션**(회전선 5초, 지구본 20초에 한 바퀴)은 장식이며 화면이 보이고 기록 중일 때만 돕니다. 절전 모드·시스템 애니메이션 끔에서는 멈춥니다.
- **로그 상한:** 세션당 20 → 100 MB. 종료 예약 64 KB와 도달 시 동작은 v0.3과 같습니다. 오래된 세션을 자동으로 지우지 않습니다.
- **중지**는 1초 길게 누르기입니다(알림의 중지 버튼은 그대로).
- **변경하지 않은 것:** 위치·GNSS 요청 값(`RequestSpec`), 권한, 자동 복구 규칙, CSV 형식. 수신 품질·카카오콜 수신율 개선 효과는 없습니다.
- 지도 윤곽: Natural Earth(퍼블릭 도메인), world-atlas 2.0.2 land-110m을 단순화.

# v0.3.0 관측 강화 + 자동 복구 (Q-1128-G1I, 미배포 후보)

- **자동 복구(§18):** 실행 중에는 `START_STICKY`. OS가 프로세스를 종료한 뒤 시스템이 서비스를 재생성하면(intent=null) 저장된 `run_intent`·`last_mode`로 새 세션을 시작합니다. 앱 정지 버튼·작업 관리자 중지·강제 중지(`REASON_USER_REQUESTED`)는 재시작하지 않고 공백에서 뺍니다. 복원 순서: 중단(halted) 확인 → run_intent → 직전 종료 사유 → 같은 부팅 10분 창 3회/시작 실패 연속 2회 → 시도 기록 commit(실패 시 재시작 안 함) → 시작. 중단은 앱에서 직접 시작할 때만 해제됩니다. 삼성 등 OEM이 재생성을 해 준다는 보장은 없습니다.
- **새 권한 없음:** `ACCESS_BACKGROUND_LOCATION`·`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`를 추가하지 않습니다(`check_security.py`가 거부). 배터리 최적화는 설정 목록 화면 이동만 안내합니다. 재시작이 막히면 "눌러서 다시 켜기" 알림으로 앱을 열어 전경에서 시작합니다.
- **기록(schema 3):** events.csv에 `PREV_EXIT`·`USER_STOP_EXTERNAL`·`SERVICE_STARTED`·`FGS_STARTED`·`LOCATION_REGISTERED`·`FIRST_FIX`·`AUTO_RESTART`·`RECOVERY_GAP`·`RESTART_BLOCKED`·`RESTART_HALTED`·`LOG_CAP` 등 추가(열 변경 없음). 공백의 "켜짐"은 첫 유효 fix 시각입니다. `gnss_measurements.csv` 끝에 `adr_valid_count,multipath_detected_count,clock_interval_ms` 추가, ACTIVE에 `gnss_constellation.csv`(위성계×대역 5초 요약) 추가, 세션 시작 시 `GNSS_HW`·`GNSS_CAPABILITIES`·`FULL_TRACKING_REQUESTED`(요청값) 기록.
- **로그 상한(v0.4.0에서 100 MB로 변경):** 세션 폴더당 20 MB 하드 상한(메타데이터 포함, 종료 이벤트 예약 64 KB). 도달 시 요약 기록만 멈추고 `LOG_CAP` 기록, 위치 서비스는 계속합니다.
- **요청 불변:** 위치·GNSS 요청 파라미터는 v0.2.8과 같으며 `RequestSpec` 한 곳에서만 만들어 수동 시작·자동 재시작이 동일합니다(단위시험 고정). 요청 불변이 전력 불변을 뜻하지는 않습니다(가동 시간 증가).
- 설계: jarvis-bot `docs/GNSS_KEEPER_ADVANCED_OPTIMIZATION_FEASIBILITY_REPORT_v1.3.md` §3·§18. 실기기 검증(§18-8)과 카산드라 확인·대표 승인 전 설치·배포하지 않습니다.

# v0.2.9 상태 대시보드

발열·위치 갱신·실행·인터넷·절전·이 앱 위치 권한을 색상과 문구로 표시합니다. [표시 기준과 검증 범위](verification/DASHBOARD_029.md)를 참고하세요. 기존 전용 서명을 유지하므로 v0.2.7/0.2.8 위에 업데이트하며, 기존 로그를 삭제하지 않습니다. 이 기능은 카카오콜 수신률 향상 증거가 아닙니다.

# GNSS Keeper v0.2.8

Android 12 이상에서 위치 전달을 관찰하고, 사용자가 선택하면 GNSS 유지 요청을 추가하는 기록 앱입니다. 카카오콜 수신률 향상 효과는 확인되지 않았습니다.

- **PASSIVE 관찰:** 다른 앱/시스템이 생성한 위치만 받습니다. GPS 직접 요청·GNSS 상태/Raw 등록을 하지 않습니다. 다른 위치 요청이 없으면 수신이 없을 수 있습니다.
- **ACTIVE 유지:** 동일 PASSIVE 관찰기를 유지하면서 별도 GPS 요청·GNSS 상태·full tracking 측정을 추가합니다. GPS 직접 콜백은 진단 자료입니다.
- 카카오 기사앱 직접 통신, 접근성, 화면 캡처/자동 클릭, 콜 감시, 좌표 위조, 자동 업로드 기능이 없습니다.

## 실행과 기록

정확한 위치 권한과 기기 위치 설정이 필요합니다. Android 12의 위치 요청에는 FINE/COARSE를 함께 사용합니다. Android 13 이상 알림을 거부해도 시작할 수 있으며 앱 화면에서 실행 상태를 확인할 수 있습니다. 실행 버튼은 사용자가 앱을 연 상태에서 누릅니다. (v0.2.9까지) 서비스 자동 재시작은 사용하지 않습니다 — v0.3.0은 위 자동 복구 참조.

시작·모드 전환마다 고유한 세션 폴더를 만듭니다. 파일 기록과 종료는 별도 직렬 작업 스레드에서 처리하고 저장 실패·대기열 초과를 정상 실행으로 표시하지 않습니다.

| 파일 | 용도 |
|---|---|
| observer_passive.csv | 양 모드 공통 주 기록. 원 공급자, fix/수신 단조 시각, 위치·추정 정확도·속도·방위·고도, epoch·중복·경계·mock 표식 |
| diagnostic_gps.csv | ACTIVE의 GPS 직접 콜백 진단. 공통 주 기록에 합치지 않음 |
| gnss_status.csv / gnss_measurements.csv | ACTIVE GNSS 진단. PASSIVE에서는 측정하지 않음 |
| events.csv / session.json | 시작·종료·구독 이벤트, 세션/조건 식별자와 단조 시각. OPEN/END 누락은 불완전 기록 |

원본은 앱 전용 `Android/data/kr.magi.gnsskeeper/files/gnss_logs/`에 저장하며 외부 저장소가 없으면 내부 filesDir로 대체합니다. 자동 클라우드 백업·D2D에서 앱 데이터를 제외하도록 명시했습니다. 실제 제조사 이전 도구의 정책 집행은 별도 Galaxy 검증이 필요합니다. 앱 전용 저장소는 암호화 기능 자체를 뜻하지 않습니다. 기록을 중지한 후 **로그 내보내기 → 세션 선택(또는 전체 선택) → 선택한 기록 내보내기**를 누르면 Android 저장 창에서 ZIP 저장 위치를 지정할 수 있습니다. 저장한 ZIP을 선택한 폴더에서 찾아 첨부하면 됩니다. 원본 로그는 유지되며 ZIP에는 파일별 SHA256과 세션 정보가 포함됩니다. ZIP 자체는 암호화되지 않으므로 저장 위치와 공유 대상을 확인하세요. [내보내기 규격·시험](verification/EXPORT_028.md)을 참고하세요.

신선도는 5초 기준으로 표시합니다. 콜백 등록과 실제 수신은 구분되며 오래된 위치·위성·Raw 값은 N/A입니다. 대역 항목 수는 고유 위성 수나 정확한 GPS L5 위성 수가 아닙니다.

## 실험 해석

동일 단말·동일 내비 상태(N층)에서 Keeper PASSIVE(K0)와 ACTIVE(K1)만 바꿉니다. 양쪽 `observer_passive.csv`를 사용하고 원 공급자별 표본·비중·결측·무수신 구간을 보존합니다. GPS 직접 CSV와 PASSIVE CSV를 비교하지 않습니다. 정확도 등의 품질 비교는 동일 `source_provider` 층에서만 수행하고 공통 표본 부족은 N/A로 남깁니다. 순서·시간대·경로·잠금·발열·잔류 효과를 통제해야 합니다.

OS 추정 정확도는 실제 절대오차가 아니며 이 관찰 좌표를 카카오 기사앱이 그대로 사용했다는 의미도 아닙니다. 기존 ‘내비 ON/Keeper OFF’ 대 ‘내비 OFF/Keeper ON’ 비교로 Keeper 단독 효과를 판단하는 계획은 사용하지 않습니다. 시험 규격·증거 및 미완료 항목은 [verification/REPAIR_027.md](verification/REPAIR_027.md)를 참고하세요.

## 빌드와 검증

compile/target SDK36, minSDK31, AGP9.4.0, Gradle9.6.0, JDK21(테스트 포함).

```
python3 verification/check_security.py
gradle :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease --no-daemon
```

CI는 비디버그 릴리스 미서명 APK와 시험 증거를 만들며 설치 파일은 기존 전용키로 서명한 후 제공합니다. 패키지는 `kr.magi.gnsskeeper`, versionCode는 12(v0.3.0)입니다. v0.2.6 기준 인증서 SHA256은 `0bd45bc4ab9f0795c1f960cd40334b8fa02e5bd7eebc7ee1066add68e816c251`이며 반드시 일치해야 합니다. 키·암호·실제 이동 기록을 저장소나 CI에 올리지 않습니다.

v0.2.6과의 실제 업데이트/로그 보존, 권한·잠금·장시간 동작, 실제 클라우드 복원 및 Galaxy D2D, 다른 검증자의 독립 재현은 별도 완료 증거가 필요합니다. 인증서 불일치를 해결하기 위해 기존 앱을 자동 삭제하거나 로그를 지우지 않습니다. 과거 S19 19건과 SR05 4건은 수정 전 원본 증거로 별도 보존합니다.
