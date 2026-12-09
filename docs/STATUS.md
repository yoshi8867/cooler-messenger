# 꿀메신저 — 진행 상황 (2026-12-09 기준)

다른 PC(집)에서 이어서 작업할 때 이 파일부터 읽는다.

## 무엇인가
교무실 PC의 쿨메신저 쪽지를 폰에서 받고·보내는 개인용 안드로이드 앱.
`교무실 PC(쿨메신저 + 꿀메신저PC) ⇄ Render 중계(암호문만 건넴) ⇄ 폰 앱`. 내용은 PC 와 폰만 아는 열쇠로 암호화한다.

- 기획안: `docs/PLAN.html` (브라우저로 연다. 화면 시안은 4번)
- 폰 ⇄ PC 규약: `docs/protocol.md`
- 중계 서버: `relay/` (+ 루트의 `render.yaml`)
- PC 프로그램 「꿀메신저PC」: `pc/` (트레이 프로그램. `pc/build.bat` 으로 exe 를 만든다). 쿨메신저가 있는 교무실 PC 에서만 돌릴 수 있다.
  디스코드로 전달하는 「쿨패스」(`dev\coolpass`, 깃 저장소 아님)와는 별개 프로그램이다 — 2026-12-09 에 갈라냈다.

## 단계별 상태
| 단계 | 상태 |
|---|---|
| 0. 사전 시험 | 완료: 암호 규약 파이썬↔코틀린 일치, 화면 잠금 중 발송·답장, 첨부 포함 전달. |
| 1. PC 연결부 + 중계 | 완료(로컬): 가짜 폰 왕복 16/16. 새 쪽지 밀어주기(`msg`)만 실물 미확인 |
| 2. 앱 뼈대 | 완료: 뭐먹(meal-plan) 복제 → 탭 3개 자리표시, 빌드·단위 테스트 통과 |
| 3. 연결·짝짓기·메시지 받기 | 완료: 실제 폰(USB)에서 가짜 PC 와 왕복 확인 |
| 4. 조직도 | 완료(가짜 PC): 여러 겹 폴더 나무, 검색, 사람 메뉴, 즐겨찾기 |
| 5. 쓰기·회신·전달 | 완료. 받는사람 여러 명·참조(`tos`·`ccs`)도 진짜 PC 에 들어갔다(두 명 이상 실제 발송만 미확인) |
| 6. 알림 | 완료(가짜 PC): 연결 유지 서비스 + 새 메시지 알림. 오래 켜 둔 실사용은 미확인 |
| 7. 배포 | Render(`https://cooler-relay.onrender.com`)에 올림. 교무실 꿀메신저PC(트레이)가 연결부를 품고 늘 붙어 있다. 내 폰과 연동했고, 발송 잠금은 2026-12-09 에 풀었다 |

남은 일과 순서는 `docs/ROADMAP.html` 에 있다(끝난 것은 거기서 지운다).

## 집에서 시험하는 법 (가짜 PC)
쿨메신저 없이 앱을 끝까지 돌려 보려고 PC 자리에 `tools/fake_pc.py` 를 세운다(표본 쪽지·조직도, 발송은 보낸 척).
```
python -X utf8 relay/server.py          # 중계 서버 (127.0.0.1:8787)
python -X utf8 tools/fake_pc.py         # 짝짓기 링크를 찍어 준다. 엔터 = 새 쪽지, --every 30 = 30초마다
adb reverse tcp:8787 tcp:8787           # USB 폰·에뮬레이터가 127.0.0.1 로 붙게 (USB 가 끊기면 다시)
python -X utf8 tools/fake_pc.py --selftest
```
규약을 바꾸면 가짜 PC 도 같이 바꾼다.

## 집에서 할 수 있는 것 / 없는 것
- 할 수 있다: 앱 화면·연결 코드, 중계 서버 배포, 단위 테스트.
- 없다: PC 쪽 실물 시험(쿨메신저가 교무실 PC 에만 있다). 앱과 PC 를 잇는 왕복 시험은 교무실 PC 가 켜져 있고
  `bridge` 가 Render 주소로 붙어 있어야 한다(아직 상시 실행으로 묶지 않았다 — 꿀메신저PC 트레이 통합 전).

## 빌드
- 버전 조합을 바꾸지 않는다: AGP 9.0.1 · Kotlin 2.3.10 · KSP 2.3.6 · Gradle 9.3.1 · Compose BOM 2026.02.00 · compileSdk 36.
- 교무실 PC 는 dl.google.com 이 막혀 `settings.gradle.kts` 가 aliyun 미러를 쓴다. 집에서도 그대로 빌드된다.
- `./gradlew testDebugUnitTest assembleDebug`
- `local.properties`(SDK 경로)는 저장소에 없다 — PC 마다 만든다.

## Render 배포
`render.yaml` 대로: Web Service(Python), Root Directory `relay`, Build `pip install -r requirements.txt`,
Start `python server.py`, Health Check `/health`. 환경 변수·DB 없음.
올린 뒤 주소(`https://….onrender.com`)를 교무실 PC 의 `%APPDATA%\CoolPass\config.json` 에 `cooler_url` 로 넣는다.

## 정해진 것
- 앱은 Jetpack Compose, 뭐먹 복제 기반. 패키지 `com.yoshi0311.cooler`.
- 화면은 쿨메신저와 겉모습을 닮게, 검색창·주요 버튼은 아래에.
- 기능: 수신 · 발신 · 회신 · 전달. 첨부는 중계 서버를 거쳐 폰으로 받는다(메일로 부치는 방식은 버렸다).
- 발송 잠금(`cooler_allow`)은 2026-12-09 에 풀었다(빈 목록 = 누구에게나). 개발 중 시험 발송은 여전히 「테스트장기호」 계정에게만 한다.

## 아직 정하지 않은 것
- 알림 방식: 연결 유지(포그라운드 서비스) vs FCM — 기획안 7번. 권고는 연결 유지로 시작.
- 전화: 내선 → 직통번호 규칙.
- 디스코드 전달(꿀메신저PC)을 언제까지 병행할지.

## 알아 둘 것
- 폰에서 읽어도 쿨메신저에서는 '안 읽음'. 회신·전달·첨부 받기는 그 쪽지를 '읽음'으로 만든다.
- 제목 30자 제한(쿨메신저). 전달은 받는 사람을 이름으로만 넣을 수 있어 동명이인에게는 첨부 포함 전달 불가.
- 봉투 규약을 바꾸면 `pc/tests/test_wire.py`와 앱의 `WireTest` 기준값을 함께 바꿔야 한다.

## 교무실 PC 쪽 (2026-12-09)
- 꿀메신저PC 는 `pc\dist\꿀메신저PC.exe` 로 돌고, 윈도우 시작 때 함께 켜진다. 설정 창에 중계 서버 주소·「폰과 연동…」(QR)이 있다.
- 설정 파일 `%APPDATA%\HoneyMessengerPC\config.json` 의 `cooler_url`·`cooler_key`·`cooler_allow`(비어 있음 = 잠금 없음). 로그는 같은 폴더의 `honeypc.log`.
- PC 코드를 고치면 exe 를 다시 만들어 바꿔 끼워야 반영된다.
- 첨부: 쿨메신저는 눌러야 내려받는다 → PC 에 없으면 요청 때 내려받게 한다(그 쪽지는 '읽음'이 된다).
- 시험: `python -X utf8 pc/tests/test_wire.py`, `python -X utf8 pc/tests/live_bridge.py nosend`(쿨메신저가 켜져 있어야 한다. `nosend` 를 빼면 「테스트장기호」에게 실제로 나간다).
- 남은 일은 `docs/ROADMAP.html` 의 「교무실 PC에서 할 일」.
