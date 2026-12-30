# Storyboard

펜 태블릿에서 쓰는 개인용 스토리보드 작성 앱입니다. Kotlin, Jetpack Compose, Jetpack Ink, Room으로 만들었습니다.

## 기능

- Cut, Video, Context, Audio, Time 열로 된 표에 컷을 그리고 메모합니다.
- 펜은 그림을 그리고 손가락은 화면을 움직입니다. 펜 버튼을 누른 채 그으면 지웁니다.
- Cut 칸을 길게 눌러 끌면 순서가 바뀌고, 끌지 않고 떼면 여러 컷을 골라 한꺼번에 복제, 삭제, 시간 입력을 할 수 있습니다.
- 한 컷에 이미지를 여러 장 넣고 옮기거나 크기를 바꾸고 자를 수 있습니다.
- 목록을 50%에서 400%까지 확대하고 축소합니다.
- 실행 취소와 다시 실행을 지원합니다. 기록은 앱을 닫거나 다른 스토리보드를 열면 지워집니다.
- 스토리보드를 `.storyboard` 파일로 저장하고 열며, PDF로 내보내거나 공유합니다.

## 필요한 것

- Android 10(API 29) 이상 기기
- JDK 17 이상
- Android SDK Platform 35

Gradle 8.10.2는 처음 빌드할 때 Gradle Wrapper가 내려받습니다. 라이브러리 버전은 `gradle/libs.versions.toml`에 있습니다.

## 빌드

SDK 위치는 `ANDROID_HOME` 환경 변수나 `local.properties`의 `sdk.dir`로 지정합니다. Windows에서는 `./gradlew` 대신 `gradlew.bat`을 씁니다.

```sh
# 태블릿용 APK. 에뮬레이터용 라이브러리를 빼서 용량이 작습니다.
./gradlew :app:assembleRelease -PtabletOnly

# 에뮬레이터에서도 실행되는 APK
./gradlew :app:assembleRelease
```

결과는 `app/build/outputs/apk/release/app-release.apk`에 생깁니다.

배포용도 빌드한 PC의 디버그 키로 서명합니다. 다른 PC에서 빌드한 APK는 서명이 달라 이미 설치된 앱에 덮어 설치할 수 없습니다.

## 테스트

```sh
# 단위 테스트
./gradlew :app:testDebugUnitTest

# 기기 테스트. 끝나면 앱과 저장된 내용이 지워지므로 쓰던 기기에서는 실행하지 마세요.
./gradlew :app:connectedDebugAndroidTest
```
