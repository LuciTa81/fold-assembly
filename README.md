# Fold Assembly

Galaxy Z Fold7을 펼쳐 책상에 놓으면 화면이 AR 조립대가 됩니다. Rokid Glasses를 쓴 사람은 폰 위에 떠 있는 스마트폰 부품이나 로봇팔을 보고, 폰을 기울여 다른 각도에서 살펴볼 수 있습니다. 폰에는 위치를 알려 주는 마커와 조작 버튼이 표시되고, 모형은 안경에 녹색으로 그려집니다.

**[착용자 시점으로 보는 1분 시연](docs/media/Fold-Assembly-POV-60s.mp4)** · [MP4 다운로드](https://github.com/LuciTa81/fold-assembly/raw/refs/heads/main/docs/media/Fold-Assembly-POV-60s.mp4) · 1080p

[<img src="docs/images/fold-marker-demo.jpg" alt="착용자 시점 시연 영상 열기. 폰의 마커 위로 녹색 스마트폰 프레임이 떠 있다." width="380">](docs/media/Fold-Assembly-POV-60s.mp4)

실제 안경 착용 사진과 녹색 3D 렌더링으로 스마트폰 5단계 조립과 분해도, 로봇팔 관절 회전, 고래상어 Mosi의 유영을 보여 줍니다.

**바로 설치하기** · [Fold7용 APK](https://github.com/LuciTa81/fold-assembly/releases/download/v2.2.0/Fold-Assembly-Phone.apk) · [2.2.0 릴리스](https://github.com/LuciTa81/fold-assembly/releases/tag/v2.2.0)

## 첫 시연

실기기에서 확인한 조합은 **Galaxy Z Fold7, 카메라와 녹색 디스플레이가 있는 Rokid Glasses, Hi Rokid 앱**입니다.

1. Fold7에서 **Hi Rokid**를 열고 안경을 연결합니다. 위의 Fold7용 APK를 설치한 뒤 **조립 AR 리모컨**을 엽니다. 이 APK에 안경 앱도 들어 있습니다.
2. 리모컨에서 **Hi Rokid 연결 → 안경에 설치 → 안경에서 열기**를 누릅니다. 안경 앱 이름은 **조립 마커 AR**입니다. 처음 실행할 때 카메라 권한을 허용합니다.
3. 폰을 펼치고 **폰 마커 보드 열기**를 누릅니다. 안경으로 마커 두 개 이상을 바라보면 폰 중앙에 세로 방향의 **1단계 프레임**이 뜹니다. 1단계 보드에는 모서리 네 개와 옆면 네 개의 마커가 있습니다.
4. **다음**을 눌러 메인보드를 올려 보세요. **음성**을 누르고 “전체 길이 알려줘”라고 말하면 안경에 **150.0 mm** 치수선이 그려집니다. 이 값은 데모 스마트폰의 설계 치수입니다.
5. **분해도**를 누르면 부품 사이가 벌어집니다. 로봇팔을 선택하고 2단계 이상으로 넘기면 엄지와 검지를 붙인 채 옆으로 끌어 관절을 돌릴 수 있습니다.

![스마트폰 프레임부터 디스플레이까지 다섯 단계와 분해도 렌더링](docs/images/phone-assembly.png)

## 조작과 한국어 음성 명령

보드의 **음성** 버튼을 누르거나 빈 곳을 길게 누른 뒤 한 번에 한 명령을 말합니다. 첫 사용 시 폰 마이크 권한을 허용하세요. 한국어 인식은 Fold7의 음성 인식 서비스를 사용합니다.

| 하고 싶은 일 | 버튼 또는 동작 | 말해 볼 명령 |
| --- | --- | --- |
| 모델 바꾸기 | 스마트폰, 로봇팔, 고래상어 또는 **갤러리 ▾** | “독수리 보여줘”, “리틀 도쿄”, “줄무늬 물고기” |
| 조립 단계 이동 | **이전**, **다음**, **조립** | “로봇팔 3단계”, “다음 단계”, “조립 순서” |
| 부품 펼치기 | **분해도** | “분해도”, “단면 보여줘” |
| 모형 전체 돌리기 | **↶ 90°**, **90° ↷** | “반시계 방향으로 90도 돌려”, “기본 방향” |
| 로봇팔 관절만 돌리기 | **팔 ↶ 45°**, **팔 45° ↷** 또는 엄지·검지 드래그 | “관절 오른쪽으로 45도 돌려” |
| 스마트폰 치수 보기 | **치수**, **전체 길이** | “부품 길이 알려줘”, “전체 길이”, “치수 숨겨” |
| 높이 조절 | 폰 볼륨 버튼 또는 보드 빈 곳을 위아래로 쓸기 | “높이 올려”, “높이 내려” |
| 사진 한 장 찍기 | **사진 한 장** | “사진 한 장” |

스마트폰은 다른 모델에서 돌아올 때 세로 0도로 시작합니다. 같은 스마트폰의 조립 단계를 넘기면 직접 돌린 각도가 이어집니다. 로봇팔은 2~5단계와 분해도에서 관절을 조작할 수 있습니다. 안경의 MediaPipe 손 추적도 로봇팔 장면에서 동작합니다.

![받침에 선 OpenMANIPULATOR-X와 관절 부품이 펼쳐진 모습](docs/images/robot-arm.png)

## 갤러리

고래상어 **Mosi**는 앉아서 폰을 내려다볼 때 옆구리가 먼저 보이도록 유영을 시작합니다. 불사조와 독수리는 낮은 높이에서 날고, **리틀 도쿄**는 원작의 10초 애니메이션을 재생합니다. 줄무늬 물고기도 갤러리에서 꺼낼 수 있습니다. 아래 이미지는 앱 렌더러에서 뽑은 미리보기입니다.

<img src="docs/images/whale-shark.png" alt="옆에서 본 고래상어 Mosi의 녹색 점무늬와 등지느러미" width="350">

![날개를 편 불사조와 건물이 겹겹이 보이는 리틀 도쿄](docs/images/gallery.png)

## 마커 추적과 보정

안경 앱은 OpenCV로 마커 모서리를 찾고 보드의 위치와 기울기를 계산합니다. 각 모델의 좌표를 그 보드에 맞춰 투영하므로, 폰을 옮기면 모형도 따라옵니다. 처음에는 서로 다른 마커 두 개가 필요합니다. 자세가 잡힌 뒤에는 일부 마커가 손에 가려져도 남은 모서리와 최근 자세를 이용해 잠시 추적을 이어갑니다.

- **“마커 두 개 이상을 보세요”가 뜰 때**는 펼친 폰의 모서리나 옆면 마커가 안경 카메라에 함께 들어오도록 폰을 살짝 멀리합니다.
- **추적은 되는데 중심이 어긋날 때**는 리모컨의 **착용 위치 맞춤**에서 평소 시연 거리로 두 십자를 겹친 뒤 폰을 탭합니다. 거리마다 오차가 달라지면 **두 거리 보정**을 사용할 수 있습니다.

## 소스에서 실행하기

| 경로 | 역할 |
| --- | --- |
| [android/remote](android/remote) | Fold7 마커 보드, 한국어 음성 인식, CXR-L 연결 및 안경 앱 전송 |
| [android/glass](android/glass) | 안경 카메라, 마커 추적·보정, 모델 렌더링, 로봇팔 손 추적 |
| [android/shared](android/shared) | 장면 번호, 회전·치수 상태, 스마트폰 설계 치수 |
| [aiui](aiui) | 별도로 실행하는 Rokid AIUI·Agora 음성 에이전트 예제 |

JDK 17과 Android SDK Platform 36을 준비하고 아래 명령을 실행합니다. Windows PowerShell에서는 `./gradlew` 대신 `.\gradlew.bat`를 사용합니다.

```sh
cd android
./gradlew :remote:assembleDebug
```

폰용 APK는 `remote/build/outputs/apk/debug/remote-debug.apk`, 안경용은 `glass/build/outputs/apk/debug/glass-debug.apk`에 생성됩니다. 폰과 안경용 앱은 모두 Android API 31 이상을 대상으로 합니다.

### 검증

- **안경 렌더러**는 20개 장면의 정지·이동·기울기와 좌우 90도 회전·복귀를 검사합니다. 스마트폰 1단계는 옆면 마커 두 개만으로 첫 자세를 잡는 경우도 검사합니다. [렌더링 검사](android/glass/src/androidTest/java/dev/markerassembly/tests/TrackingSmoke.java) · [흔들림 검사](android/glass/src/androidTest/java/dev/markerassembly/tests/StabilityChecks.java)
- **폰 음성 조작**은 한국어 인식 결과로 모델 선택, 회전, 높이, 치수를 바꾸고 중복 결과가 한 번만 적용되는지 검사합니다. Fold7과 안경에서 90도 회전 전달과 150.0 mm 치수선 표시도 확인했습니다. [음성 명령 검사](android/remote/src/androidTest/java/dev/markerassembly/remote/VoiceChecks.kt)
- **Agora 예제**는 Node.js 22 이상에서 `aiui/`로 이동해 `npm ci`와 `npm test`로 검사할 수 있습니다. 네이티브 앱의 음성 명령은 Agora 계정 없이 실행됩니다. 클라우드 에이전트 통화에는 별도 Agora 프로젝트와 세션 서버가 필요하며, 이 버전에서는 실제 통화를 검증하지 않았습니다. [AIUI 예제 가이드](aiui/README.md)

## 모델 출처와 사용 조건

| 모델 | 제작자 · 라이선스 |
| --- | --- |
| 고래상어 Mosi | DigitalLife3D · CC BY-NC 4.0. [원작 및 가공 내역](android/glass/src/main/assets/Mosi-LICENSE.txt) |
| OpenMANIPULATOR-X | ROBOTIS · Apache 2.0. [모델과 관절 출처](android/glass/src/main/assets/ROBOTIS-NOTICE.txt) |
| 불사조 · 독수리 · 리틀 도쿄 | NORBERTO-3D · CC BY 4.0 / AnimalMesh 3D · CC BY-NC 4.0 / Glen Fox·Sketchfab · CC BY 4.0. [개별 원작과 크레딧](android/glass/src/main/assets/GALLERY-CREDITS.txt) |
| 줄무늬 물고기 | Quaternius · CC0 1.0. [모델 출처](android/glass/src/main/assets/Fish-LICENSE.txt) |

고래상어와 독수리의 비상업적 이용 조건은 APK에 포함된 가공 모델에도 적용됩니다. 손 추적 모델은 Google MediaPipe에서 제공합니다. AIUI 예제는 Rokid Agora Seoul Guide를 기반으로 합니다. [MediaPipe 크레딧](android/glass/src/main/assets/MediaPipe-NOTICE.txt) · [AIUI 기반 프로젝트](https://github.com/shczhen/rokid-agora-seoul-guide/tree/ef644f2c92392f9a8e3ff85df381781792eb5f57) · [AIUI 라이선스](aiui/LICENSE)
