<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-Hant.md">繁體中文</a> · <a href="README.en.md">English</a> · <a href="README.ja.md">日本語</a> · <b>한국어</b> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/dark.webp">
  <img src="assets/readme/en/hero.webp" width="100%" alt="iPhone 실기기에서 실행한 DSHarness Go 한국어 채팅 홈 화면과 플러그인 허브">
</picture>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  iPhone에서 만나는 DeepSeek Harness. 말로 아이디어를 정리하고, 수식을 함께 전개하며, 자리를 비워도 PC에서 하던 프로젝트를 그대로 이어갈 수 있습니다.
</p>

<a id="download"></a>
<p align="center">
  <b><a href="https://apps.apple.com/app/id6852107321">App Store ↗</a>　 ·　 <a href="https://testflight.apple.com/join/v1gJrgH4">TestFlight 참여 ↗</a></b>
</p>
<p align="center">
  <sub>iOS 18+ · iOS 26 네이티브 Liquid Glass　｜　<a href="https://github.com/mionio233-collab/dsharness-go/releases">릴리스 및 IPA</a>　｜　<a href="https://dsharnessgo.top/">공식 웹사이트</a>　｜　<a href="CHANGELOG.md">변경 이력</a></sub>
</p>

<p align="center">
  <a href="#live">실시간 음성</a>　·　<a href="#math">수학 수식</a>　·　<a href="#reasoning">추론 수준</a>　·　<a href="#desktop">컴퓨터 연결</a>　·　<a href="#tasks">워크벤치</a>　·　<a href="#glass">테마 및 플러그인</a>
</p>

> **처음이신가요?** DeepSeek, OpenAI, Anthropic 또는 호환 제공업체를 설정하면 바로 대화를 시작할 수 있습니다. PC 세션을 이어서 진행하려면 [컴퓨터 연결](#desktop)을 확인하세요.

<a id="live"></a>

## 실시간 음성 대화

<p align="center">
  <img src="assets/readme/en/voice.webp" width="100%" alt="iPhone 실기기의 실시간 음성 및 보이스 설정, 온디바이스 오프라인 음성 팩, 보이스 갤러리">
</p>

**채팅** 화면 입력창 오른쪽의 음파 버튼을 누르세요. 마이크를 길게 누르면 받아쓰기, 위로 밀면 취소됩니다. “토요일에 등산하기 좋을까?”라고 물은 뒤 답변을 듣다가 “잠깐, 일요일 오전으로 바꾸고 지하철역 가까운 곳으로 찾아줘”라고 바로 말해보세요. AI가 음성을 멈추고 새 요청을 이어서 듣습니다.

- **자연스러운 끼어들기**　전이중 음성 대화가 문장 단위로 응답하며 도중에 자연스럽게 말을 끊고 이어갈 수 있습니다. 스피커 사용 시 **표준(오작동 방지)**, 이어폰 사용 시 **민감**, 수동 제어 시 **탭 전용**을 선택하세요.
- **음성과 텍스트 자유 전환**　음소거 후 키보드로 입력하거나 사진·카메라 이미지를 첨부할 수 있습니다. **음성 동기화 텍스트 표시**, **실시간 대화 효과음**, **응답 자동 음성 읽기**를 지원하며 세션 중 모델과 보이스를 바꿀 수 있습니다. 임시 채팅은 종료 시 기록을 남기지 않습니다.
- **원하는 목소리 선택**　프리셋 보이스 미리듣기, 말하기 속도 및 대화 톤 조절이 가능합니다. 본인 또는 사용 허가를 받은 음성 샘플을 녹음·전사·재생해 복제하거나 텍스트 설명으로 보이스를 설계할 수 있습니다.
- **음성 전용 모델 지정**　설정된 제공업체 중 응답이 빠른 Flash 모델을 자동 우선 선택하거나, 특정 모델을 고정하거나, 현재 채팅 설정을 따를 수 있습니다. 음성 자동 선택은 메인 채팅의 추론 설정을 변경하지 않습니다.

### 실시간 대화 속 날씨·장소·주소 카드

<p align="center">
  <a href="assets/readme/en/live-weather.webp"><img src="assets/readme/en/live-weather.webp" width="31%" alt="실시간 음성 대화의 현재 기온, 강수 확률, 시간별 예보 날씨 카드"></a>
  <a href="assets/readme/en/live-places.webp"><img src="assets/readme/en/live-places.webp" width="31%" alt="상하이 주변 카페 추천과 지도 썸네일 카드"></a>
  <a href="assets/readme/en/live-address.webp"><img src="assets/readme/en/live-address.webp" width="31%" alt="카페 도로명 주소, 지도 앱 선택 및 주소 복사 시트"></a>
</p>

**실시간 날씨 확인**　“오늘 날씨 어때?”라고 물으면 현재 기온, 최고·최저 기온, 강수 확률이 카드로 표시됩니다. **기온**·**강수**·**바람** 탭을 전환해 시간별 예보를 확인하세요.

**장소와 길찾기**　“Shanghai 근처 카페 추천해줘”처럼 물은 뒤 카드를 누르면 주소를 복사하거나 설치된 고덕·바이두·텐센트·Google·Apple 지도로 바로 길찾기를 열 수 있습니다.

<sub>이미지를 누르면 크게 볼 수 있습니다. 스크린샷은 v1.3.2가 설치된 iPhone 실기기에서 Apple WeatherKit 및 MapKit으로 촬영했습니다. 소스에서 직접 빌드할 경우 날씨 카드에는 WeatherKit 권한이 필요합니다.</sub>

### 필요한 음성 팩만 선택 다운로드

| 온디바이스 엔진 | iPhone에서 가능한 기능 | 용량 |
| --- | --- | ---: |
| **SenseVoice Small** | 중국어(표준·광둥어)·영어·일본어·한국어 음성 인식(실시간 대화 및 받아쓰기) | 약 228 MB |
| **Kokoro** | 103가지 중·영 보이스로 실시간 응답, 미리듣기, 메시지 낭독 | 약 177 MB |
| **ZipVoice** | 별도 학습 없이 참조 오디오로 중·영 음성을 기기 내에서 복제 | 약 187 MB |
| **OmniVoice Q4 / Q8** | Metal 가속 다국어 합성, 음성 복제 및 텍스트 보이스 디자인(모델 가중치는 비상업적 용도 한정) | 659 MB / 1.39 GB |

**설정 → 실시간 음성 및 보이스**에서 Hugging Face 또는 미러를 선택해 이어받기와 삭제를 관리할 수 있습니다. **오프라인 인식과 합성에는 별도 음성 API 키가 필요하지 않습니다.** 답변 생성에 네트워크가 필요한지는 선택한 모델에 따라 달라지며, 클라우드 서비스와 날씨·장소 검색은 인터넷 연결이 필요합니다.

<details>
<summary><b>iPhone 음성 설정 실기기 화면, 지연 시간 및 에코 제어 보기</b></summary>

<p align="center">
  <img src="assets/readme/en/voices.webp" width="31%" alt="iPhone 온디바이스 오프라인 신경망 음성 팩">
  <img src="assets/readme/en/tones1.webp" width="31%" alt="iPhone 보이스 갤러리 및 대화 톤 설정">
  <img src="assets/readme/en/tones2.webp" width="31%" alt="iPhone 말하기 속도, 음성 동기화 텍스트, 효과음 및 끼어들기 민감도">
</p>

- **발화 종료 감지** 무음 대기 시간을 0.88초에서 0.52초로 단축했으며 문장 부호 감지 시 최소 0.34초까지 줄입니다. OmniVoice는 Metal을 미리 예열해 첫 발화 지연을 줄입니다(모델 응답 시간은 별도).
- **스피커 오작동 방지**는 하드웨어 에코 캔슬링, 일시적 볼륨 감쇠, 발화 텍스트 대조를 결합해 AI가 자신의 목소리에 스스로 끊기는 현상을 방지합니다.
- **추가 음성 엔진**으로 SiliconFlow CosyVoice2 / IndexTTS2, Fish Audio, 셀프호스팅 Fish Speech, MiniMax, OpenAI 호환 API를 지원합니다. 별도 키 입력, 기존 제공업체 재사용, 시스템 음성 폴백이 가능하며 클라우드 복제 전 샘플 업로드 권한을 확인하세요.
- **iOS 직접 빌드 시** [네이티브 음성 프레임워크 빌드 안내](iosApp/README.md)를 따라야 하며, 미링크 빌드에서는 시스템 음성을 사용할 수 있습니다.

</details>

<a id="math"></a>

## 수학 기호와 LaTeX 수식

<p align="center">
  <img src="assets/readme/en/math.webp" width="100%" alt="iPhone 실기기에서 가우스 적분을 실시간 미리보고 수식 첨부로 확정하는 화면">
</p>

1. **입력**　`ƒx`를 눌러 분수, 제곱근, 위/아래 첨자, 적분, 합, 극한, 구간 함수를 삽입하세요. `±`, `α`, `π`, `≤`, `≥`, `→` 기호를 바로 고르거나 LaTeX 전체를 붙여넣을 수 있습니다.
2. **확정**　실시간 미리보기를 확인한 뒤 **수식 확인**을 누르세요. 수식이 사진 첨부 칩처럼 정리되고 입력창이 비워지므로 “이 적분이 왜 √π의 절반인가요?”처럼 이어서 질문할 수 있습니다. 모델에는 원본 LaTeX가 전달됩니다.
3. **읽기**　인라인 수식은 문장과 자연스럽게 어우러지고 긴 수식은 가로 스크롤을 지원합니다. 행렬, 벡터, 이항계수, 여러 줄 분수까지 입력창·메시지·답변·표 전체에서 오프라인 네이티브 조판으로 렌더링됩니다.

**아래 수식을 복사해 테스트해 보세요**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

최신 버전은 여러 줄의 순수 LaTeX 인식을 개선하고 수식 재전송 및 경로 오인식을 수정했습니다. Markdown 표는 가로 스크롤, CSV / Markdown 복사, 긴 셀 자동 줄바꿈, 크기 제한, 헤더 및 첫 열 고정을 지원합니다.

<a id="reasoning"></a>

## 5단계 추론 수준과 별빛 슬라이더

<p align="center">
  <a href="assets/readme/en/reason.webp"><img src="assets/readme/en/reason.webp" width="100%" alt="iPhone 사고 수준 패널(높음 단계, 고속 가속 활성화 시 청보라 별빛 슬라이더)"></a>
</p>

상단 모델 이름을 눌러 **사고 수준**을 여세요. 왼쪽부터 **끄기, 낮음, 보통, 높음, Ultra**까지 슬라이드할 수 있습니다. 간단한 문장 다듬기는 낮게, 단계적 증명이나 아키텍처 설계는 오른쪽으로 높여 사용하세요.

**Ultra**를 선택하거나 왼쪽 **⚡ 고속 가속**을 켜면 파란 트랙이 청보라 그라데이션과 유성 애니메이션으로 바뀝니다. 오른쪽 초기화 화살표를 누르면 **보통** 단계로 돌아가고 가속이 꺼집니다. 지원 추론 파라미터는 모델마다 다릅니다.

<details>
<summary><b>iPhone 실기기에서 모델 메뉴, 기본 슬라이더, 별빛 효과 비교</b></summary>

<p align="center">
  <a href="assets/readme/en/models.webp"><img src="assets/readme/en/models.webp" width="31%" alt="모델 메뉴의 사고 수준 진입점"></a>
  <a href="assets/readme/en/standard.webp"><img src="assets/readme/en/standard.webp" width="31%" alt="높음 추론(고속 가속 꺼짐)"></a>
  <a href="assets/readme/en/stars.webp"><img src="assets/readme/en/stars.webp" width="31%" alt="높음 추론(고속 가속 켜짐)"></a>
</p>

</details>

<a id="desktop"></a>

## 컴퓨터 연결

<p align="center">
  <a href="assets/readme/en/desktop.webp"><img src="assets/readme/en/desktop.webp" width="100%" alt="iPhone의 LAN QR 스캔 및 페어링 키 입력 패널과 연결 일러스트"></a>
</p>

PC에서 작업이 실행 중일 때 자리를 비워도 iPhone에서 진행 상황을 확인하고, 추가 지시를 보내며, 도구 질문에 답하고, 작업 승인과 파일 수신을 처리할 수 있습니다.

1. 아래 명령으로 컴퓨터에 [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16)를 설치합니다.
2. iPhone 사이드바에서 **컴퓨터에 연결**을 엽니다. 같은 계정으로 로그인하면 릴레이를 통해 온라인 PC를 바로 선택할 수 있습니다.
3. 같은 LAN 환경에서는 **기타: LAN QR 스캔 / 페어링 키 붙여넣기**를 펼쳐 QR 코드를 스캔하거나 페어링 링크·키를 붙여넣을 수 있습니다.

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

데스크톱 플러그인 `0.6.4-desktop.16`은 DSH 0.3과 React 19를 지원하며 대화형 `questions`와 Liquid Glass 제어 패널을 제공합니다.

<a id="tasks"></a>

## 워크벤치와 자동화

<p align="center">
  <a href="assets/readme/en/workspace.webp"><img src="assets/readme/en/workspace.webp" width="100%" alt="새 자동화의 반복 일정·도구 권한 설정과 iPhone 워크벤치"></a>
</p>

**매일 아침 브리핑 예약**　사이드바의 **예약됨**에서 **새 자동화**를 만들고 “어제 프로젝트 진행 상황을 요약하고 오늘 팔로우업할 3가지를 정리해줘”라고 적어보세요. 모델, 보관 워크스페이스, 실행 시각을 정하고 파일 쓰기·웹 가져오기·이미지 생성 권한을 개별 제어할 수 있습니다. 실행 기록에서 전체 대화와 보고서를 확인합니다.

**iOS 예약 실행**　백그라운드 실행은 시스템 스케줄링에 따릅니다. 정확한 시각에 트리거하려면 **단축어 → 개인용 자동화**에서 DSHarness 자동화 동작을 연결하세요.

**워크벤치 열기**　입력창 옆 `+`를 누르고 **워크벤치 열기**를 선택합니다. **빠른 실행**에서 파일·공유 도구를 사용하고, **터미널**에서 샌드박스 탭을 전환하며, **타임라인**에서 도구 호출 과정을 확인하세요. 답변 생성 중에도 다음 메시지를 대기열에 넣을 수 있습니다.

<p align="center">
  <a href="assets/readme/en/ios-actions.webp"><img src="assets/readme/en/ios-actions.webp" width="23%" alt="채팅 도구 및 첨부 메뉴"></a>
  <a href="assets/readme/en/bench.webp"><img src="assets/readme/en/bench.webp" width="23%" alt="워크벤치 빠른 실행"></a>
  <a href="assets/readme/en/terminal.webp"><img src="assets/readme/en/terminal.webp" width="23%" alt="샌드박스 터미널"></a>
  <a href="assets/readme/en/schedule.webp"><img src="assets/readme/en/schedule.webp" width="23%" alt="새 자동화 편집기"></a>
</p>

<details>
<summary><b>임시 채팅 및 기록 관리</b></summary>

프롬프트를 가볍게 시험해 보고 싶다면 **임시 채팅**을 사용하세요. 나가면 기록이 남지 않습니다. 기존 대화는 워크벤치에서 리플레이할 수 있고 DeepSeek에서 내보낸 `conversations.json` 가져오기도 지원합니다.

<p align="center">
  <a href="assets/readme/en/temporary.webp"><img src="assets/readme/en/temporary.webp" width="31%" alt="임시 채팅 화면"></a>
</p>

</details>

### 로컬 모델, 멀티모달 및 휴대폰 기능

<p align="center">
  <a href="assets/readme/en/local.webp"><img src="assets/readme/en/local.webp" width="31%" alt="로컬 모델 GGUF 가져오기, 미러 선택 및 저장소 관리"></a>
  <a href="assets/readme/en/media.webp"><img src="assets/readme/en/media.webp" width="31%" alt="이미지·음악·비디오 멀티모달 제공업체 설정"></a>
  <a href="assets/readme/en/skills.webp"><img src="assets/readme/en/skills.webp" width="31%" alt="Siri 단축어, 시스템 권한 수준 및 로컬 AI 스킬"></a>
</p>

**로컬 모델**에서 GGUF 파일을 가져오거나 다운로드를 관리하며, 모델 선택 전 기기 메모리 안내를 확인할 수 있습니다. **멀티모달**에서는 이미지·음악·비디오 제공업체를 각각 설정할 수 있습니다. **휴대폰 기능 및 AI 스킬**에서 Siri 단축어, 시스템 권한, `SKILL.md`를 관리하거나 워크스페이스를 읽기 전용으로 제한할 수 있습니다.

<a id="glass"></a>

## Liquid Glass, 플러그인 및 공유 카드

<p align="center">
  <a href="assets/readme/en/looks.webp"><img src="assets/readme/en/looks.webp" width="100%" alt="Liquid Glass 공유 카드, 테마·블러 옵션 및 플러그인 허브"></a>
</p>

**테마 및 Liquid Glass**에서 색상, 블러 강도, 앱 아이콘을 바꾸거나 [플러그인 허브](https://github.com/mionio233-collab/dsh-go-plugins)에서 유리 재질, 사고 애니메이션, 데스크톱 펫을 추가할 수 있습니다. 대화를 공유하려면 워크벤치에서 **공유 카드 만들기**를 눌러 포함할 턴 수와 질문·통계 표시 여부를 고른 뒤 저장하거나 공유하세요.

<details>
<summary><b>테마, 아이콘, 플러그인 및 공유 카드 실기기 화면 보기</b></summary>

<p align="center">
  <a href="assets/readme/en/theme.webp"><img src="assets/readme/en/theme.webp" width="23%" alt="외관, 강조 색상 및 앱 아이콘 설정"></a>
  <a href="assets/readme/en/appearance.webp"><img src="assets/readme/en/appearance.webp" width="23%" alt="테마 플러그인, 블러 강도 및 Slim Mode"></a>
  <a href="assets/readme/en/plugins.webp"><img src="assets/readme/en/plugins.webp" width="23%" alt="플러그인 허브"></a>
  <a href="assets/readme/en/share.webp"><img src="assets/readme/en/share.webp" width="23%" alt="스냅샷 카드 공유 미리보기"></a>
</p>

</details>

## 최근 업데이트 · 12월 25일–30일

| 영역 | 주요 변경 사항 |
| --- | --- |
| 네이티브 iOS 워크벤치 | SwiftUI 및 iOS 26 Liquid Glass 적용. 4단계 작업 모드와 승인 수준, 최대 16회 도구 호출, 샌드박스 터미널, 캘린더·미리 알림·지도·공유·단축어 연동 지원. Anthropic 도구 결과와 추론 예산 처리 수정. |
| 대화 및 워크스페이스 | 대화별로 초안, 첨부, 수식, 작업 모드, 워크스페이스를 독립 유지. 백그라운드 작업이 현재 입력창을 막지 않으며 세션 단위 증분 저장으로 기록 유실 및 삭제된 대화 재등장을 방지. |
| 문서 및 생성 | Word·PowerPoint·Excel 네이티브 생성 및 보기 지원. Office 호환성과 사진 저장 오류 개선. 이미지·음악·비디오 생성, HTML / SVG / PDF / ZIP / 코드 / 미디어 인앱 뷰어, 대화 리플레이, 유리 스타일 공유 카드 지원. |
| 외관 및 플러그인 | 5가지 테마, 3단계 블러, 4가지 앱 아이콘, 채팅·작업 전환 도트 웨이브, 상단 점진적 블러, 다크 오로라 배경 적용. 120 Hz 디스플레이에 맞춘 플러그인 허브 스크롤, 이미지 캐시 및 스트리밍 최적화. |
| 계정 및 언어 | 7개 인터페이스 언어(简体中文, 繁體中文, English, 日本語, 한국어, Español, Français)와 위치 권한 안내 완성. 가입 전 사용자명 검증, 재시도 시 인증 재사용, 앱 내 계정 삭제, 토큰 갱신·자격 증명 정리·데스크톱 인증서 검증 강화. |
| 자동화 및 파일 | 예약 작업 지원. 읽기 전용 권한 강제, 동일 이름 첨부 파일 분리 저장, 가져오기 및 모델 교체 전 사전 검증 추가. |

App Store 및 TestFlight 빌드는 각 배포 채널을 통해 업데이트됩니다. GitHub 빌드는 앱 내 업데이트 확인 기능을 유지합니다.

## 설치 및 소스 코드

- **바로 사용하기**　[App Store](https://apps.apple.com/app/id6852107321)(일회성 구매) 또는 [TestFlight 공개 베타](https://testflight.apple.com/join/v1gJrgH4)에서 설치하세요. App Store 버전은 중국 본토 외 지역에서 현지 스토어 가격으로 제공됩니다.
- **직접 빌드하기**　[iOS v1.3.2 소스](iosApp)와 [Xcode 빌드 가이드](iosApp/README.md)를 참고하세요. [GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases)의 미서명 IPA는 직접 서명이 필요합니다.

<sub>이 페이지의 모든 앱 스크린샷은 iPhone 실기기의 한국어 UI에서 직접 촬영했으며, 일부 화면은 관련 영역만 발췌하고 개인 도메인을 마스킹했습니다. 배포 채널에 따라 기능과 업데이트 일정이 다를 수 있습니다.</sub>

[전체 변경 이력](CHANGELOG.md) · [피드백](https://github.com/mionio233-collab/dsharness-go/issues) · [개인정보 처리방침](https://dsharnessgo.top/privacy.html) · [이용약관](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [서드파티 라이선스](THIRD_PARTY_LICENSES)

DSHarness Go는 독립적으로 개발된 서드파티 모바일 클라이언트이며 DeepSeek과 제휴·대리·협력·보증 관계가 없습니다. DeepSeek Harness 관련 명칭, 로고, 상표 및 저작권은 DeepSeek에 귀속됩니다. 서드파티 구성 요소 및 커뮤니티 에셋은 각 권리자의 라이선스를 따릅니다.
