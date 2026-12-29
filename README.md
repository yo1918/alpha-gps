# Alpha GPS

> **포크 안내 (GPL-3.0)**
>
> 이 저장소는 [Saschl/alpha-gps](https://github.com/Saschl/alpha-gps)(`GPL-3.0`)를 기반으로 `2026-12-28`에 수정한 포크이며, 동일한 `GPL-3.0-or-later` 라이선스로 배포됩니다.
>
> **추가된 핵심 기능**
> 1. **5GHz Wi-Fi Direct GO 직결 FTP**: `DIRECT-AG-AlphaGPS` / `192.168.49.1:2121` 직결 수신으로 셀룰러 인터넷을 유지하고 모바일 데이터를 공유하지 않습니다. `LocalOnlyHotspot`·기존 Wi-Fi 폴백과 Android 17 `ACCESS_LOCAL_NETWORK` 및 Qualcomm 거짓 `onFailure(0)` 응답에 대응합니다.
> 2. **무음 백그라운드 수신**: 독립 `connectedDevice` Foreground Service, `IMPORTANCE_LOW` 무음 단일 요약 알림, 빠른 설정 타일, 무전송 자동 종료 타이머를 지원합니다.
> 3. **EXIF 기종·날짜 4종 폴더 정리**: `단일 폴더` / `기종 / 날짜` / `기종_날짜`(기본) / `날짜_기종` 4종 모드를 제공하며, `ILCE-7RM6→A7R6`, `ILCE-7CM2→A7C2`, `ILCE-7M4→A7M4`, `ILCE-7M5→A7M5`, `ILCE-6000→A6000` 단축명을 적용합니다. 영상이나 EXIF가 없으면 BLE 연결 카메라명으로 폴백합니다.
> 4. **RAW 분리 저장**: 기본값은 RAW 무시이며, 옵션을 켜면 `Download/AlphaGPS_RAW`에 분리 저장합니다.
> 5. **전체 한국어 UI 지원**: `values-ko` 전체 번역과 앱 내/시스템 언어 자동 등록을 지원합니다.
>
> **유지 및 변경 사항**: 기존 BLE GPS 지오태깅·자동 재연결·Always On 동작은 변경하지 않았습니다. 기부 팝업은 비활성화했고, 도움말 화면에 원작자 후원 안내 및 포크 버그 제보 링크([yo1918/alpha-gps/issues](https://github.com/yo1918/alpha-gps/issues))를 제공합니다.
>
> ---
>
> **Fork Notice (GPL-3.0)**
>
> Modified on `2026-12-28` from [Saschl/alpha-gps](https://github.com/Saschl/alpha-gps) (`GPL-3.0`). Distributed under the same `GPL-3.0-or-later` license.
>
> **Key Fork Additions**
> 1. **5GHz Wi-Fi Direct GO local FTP**: Direct transfer via `DIRECT-AG-AlphaGPS` / `192.168.49.1:2121` while keeping cellular internet active and without sharing mobile data, with `LocalOnlyHotspot` and existing Wi-Fi fallbacks plus Android 17 `ACCESS_LOCAL_NETWORK` and Qualcomm false `onFailure(0)` handling.
> 2. **Silent background receiving**: Independent `connectedDevice` Foreground Service, single silent `IMPORTANCE_LOW` summary notification, Quick Settings tile, and idle auto-stop timer.
> 3. **EXIF model & date folder organization (4 modes)**: `Flat` / `Model / Date` / `Model_Date` (default) / `Date_Model`, mapping `ILCE-7RM6→A7R6`, `ILCE-7CM2→A7C2`, `ILCE-7M4→A7M4`, `ILCE-7M5→A7M5`, `ILCE-6000→A6000`, with BLE-connected camera name fallback for videos or missing EXIF.
> 4. **Separate RAW storage**: RAW files are ignored by default; when enabled, they are saved separately to `Download/AlphaGPS_RAW`.
> 5. **Full Korean UI localization**: Complete `values-ko` translation with automatic in-app/system language registration.
>
> **Unchanged & Notes**: Existing BLE GPS geotagging, auto-reconnect, and Always On behavior remain unchanged. Donation popups are disabled, and the Help screen links to upstream support and fork issue reporting ([yo1918/alpha-gps/issues](https://github.com/yo1918/alpha-gps/issues)).

**Website: [alphagps.app](https://alphagps.app)** — features, supported cameras and FAQ.

<p>
  <a href="https://apps.apple.com/us/app/alpha-gps-camera-geotagging/id6760982303"><img width="144" height="48" alt="Download on the App Store" src="Download_on_the_App_Store_Badge_US-UK_RGB_blk_092917.svg" /></a>&nbsp;
  <a href="https://play.google.com/store/apps/details?id=com.saschl.cameragps"><img width="162" height="48" alt="Get it on Google Play" src="https://github.com/user-attachments/assets/775cb6fc-a297-4208-9249-43291c52d045" /></a>&nbsp;
  <a href="https://f-droid.org/packages/com.saschl.cameragps/"><img width="161" height="48" alt="Get it on F-Droid" src="website/public/branding/fdroid-badge.svg" /></a>
</p>

You can also get the Android APK
from [GitHub Releases](https://github.com/Saschl/alpha-gps/releases) and install it directly on your
phone, or add the repository URL to Obtainium.

<a href="https://hosted.weblate.org/engage/alpha-gps/">
<img src="https://hosted.weblate.org/widget/alpha-gps/svg-badge.svg" alt="Übersetzungsstatus" />
</a>


## What is it?

App for transmitting location data to sony cameras. I was fed up with the official app and found a python script (https://github.com/anoulis/sony_camera_bluetooth_external_gps) that got the protocol right, so I thought let's make a better app.

Also big thanks to https://github.com/mlapaglia/AlphaSync which provided insights into how to enable the functionality for devices that use the Sony creators's app instead of Imaging Edge.

It makes use of the companion device manager APIs of Android which *should* provide a reliable way to launch the transmission even when the app is in the background and the screen is off. However, due to limited devices, there might be differences. I have tested Android 10, 12, 13, 15 and 16 up to now, but your mileage may wary

> [!NOTE]
> I will move and add documentation to the new webpage at https://alphagps.app in the future


## Error monitoring with Sentry

<a href="https://sentry.io/">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="website/public/branding/sentry-light.svg" />
    <img src="website/public/branding/sentry-dark.svg" width="200" alt="Sentry" />
  </picture>
</a>

Alpha GPS uses [Sentry](https://sentry.io/) for error monitoring. The iOS and Google Play versions
use Sentry for crash reports and diagnostic logs to help find and fix bugs. Reporting is opt-in and
can be disabled in settings at any time. The F-Droid version does not include Sentry.

## Prepare a source checkout

Before building Android, initialize the pinned libheif and libde265 source submodules:

```bash
git submodule update --init --recursive
```

Run this again after pulling changes that update the dependencies. Native builds use these local
sources without downloading dependencies. F-Droid build recipes must enable `submodules: true`.

## How can I contribute?
As the project is open source, contributions are welcome! Just check out the repo, open Android Studio and create a Pull Request.

For a walkthrough of the connection layers, sessions, live view, photo transfer, and coroutine
lifetimes, start with the [Wi-Fi architecture guide](docs/wifi-architecture.md).

If you wish to improve the translations, the project is also available on Weblate. Check it
out [here](https://hosted.weblate.org/engage/alpha-gps/)

iOS permission messages use the String Catalog `iosApp/alphagps/InfoPlist.xcstrings`. A separate
Weblate component can translate `localization/ios/*.xliff` using **XLIFF 1.2 with Apple
extensions**. The local bridge exports/imports these files with Xcode while preserving the catalog
format; no legacy `.strings` files are needed.
See [the iOS localization bridge](tools/ios_localization/README.md) for commands, Weblate settings,
source-update ordering and adding languages.

If you want to contribute financially, consider supporting my work via [Buy Me A Coffee](https://buymeacoffee.com/wj8tism4dq)

<a href="https://buymeacoffee.com/wj8tism4dq"><img width="244" height="54" alt="bmc-brand-logo" src="https://github.com/user-attachments/assets/59ffdcd5-d287-479f-b067-d97b67519691" /></a>


## How does it work?

### Associate the device
- Make sure you grant the app the needed permissions. Background location is important so that the app runs properly when the phone is not in use.
- Select Start and follow the instructions. Make sure bluetooth is turned on and the camera is in coupling mode (if it was not coupled before already, then this step is not neccesary). The app should prompt you to bond the device if needed.
- After selecting the device, it should appear on the list of associated devices and will start transmitting the location data.
- When turning off the camera, the transmission will stop. Once android realizes the device is gone, the service will also be destroyed, releasing any resources the app uses.
- Check the logs if any issues are found and post them here.

## It doesn't work!

As always with Android, not all devices are created equal. Different manufacturers might implement Android features differently or even produce bugs while doing the customizations. For troubleshooting you can try the following steps.

- Turn off the camera - wait one minute - turn it on again
- Remove the association and try again (tap on the device on the main screen to get to this option)
- Check if any battery optimizations are active (those shouldn't hurt the app, but one never knows). Also see https://dontkillmyapp.com for instructions
- Use the "Always On" mode. In the device details screen (accessible by tapping the device name on the main screen), enable the "Always on" toggle. This will start a Foreground Service which will stay active as long as the option is enabled. This might potentially use more battery, but I have optimized it that it more or less idles when the camera is not connected. That means:
   - No location data will be accessed
   - No transmission of data is performed
until the device is connected again (this will happen automatically once the camera is turned on again, no action required from your side!

### Still no luck?
 - Feel free to open an issue here on Github and paste the logs if possible (accessible from the main screen by clicking on the icon with the three lines). I will take a look then

## Which cameras are supported?

Sony cameras that support Bluetooth location linking with Imaging Edge Mobile or Creators' App
should work. GPS geotagging has been confirmed on these models:

- A1
- [A7 III](https://github.com/Saschl/alpha-gps/issues/260)
- [A7 IV](https://github.com/Saschl/alpha-gps/issues/301)
- [A7 V](https://github.com/Saschl/alpha-gps/issues/79)
- A7C II — confirmed by email.
- [A7R III](https://github.com/Saschl/alpha-gps/issues/95#issuecomment-5609520240) — enable
  **Location Info. Link** in the camera menu.
- [A7R V](https://github.com/Saschl/alpha-gps/issues/199)
- [A7R VI](https://github.com/Saschl/alpha-gps/issues/368) — GPS geotagging, remote shutter and
  time correction confirmed; Wi-Fi features did not work.
- [A99 II](https://github.com/Saschl/alpha-gps/issues/294) — GPS confirmed; remote control, time
  correction and area adjustment were disabled in the report.
- [A6400](https://github.com/Saschl/alpha-gps/issues/195)
- [A6500](https://github.com/Saschl/alpha-gps/issues/301) — geotagging confirmed; other features are
  limited by the camera's capabilities.
- [A6700](https://github.com/Saschl/alpha-gps/issues/294)
- [ZV-1](https://github.com/Saschl/alpha-gps/issues/100)
- [ZV-E10](https://github.com/Saschl/alpha-gps/issues/67#issuecomment-3678222970)
- [DSC-HX99 / DSC-RX10 IV](https://github.com/Saschl/alpha-gps/issues/376) — GPS geotagging and
  automatic reconnection confirmed; the reporter notes the other features were not tested in
  depth.

These are user reports of geotagging, not a guarantee that every model supports remote shutter or
all time-sync options. Wi-Fi-only models such as the
[A6000](https://github.com/Saschl/alpha-gps/issues/236) cannot use Bluetooth geotagging. Reports are
welcome, as I do not own all
cameras! [Share your results](https://github.com/Saschl/alpha-gps/issues).


<img width="242" height="512" alt="unnamed (1)" src="https://github.com/user-attachments/assets/0ee0e403-70a1-431c-bb68-99ddf03b95c3" />

<img width="242" height="512" alt="unnamed (3)" src="https://github.com/user-attachments/assets/7acf30f5-3bbd-4d66-a5c0-bd779c47ccc8" />
<img width="242" height="512" alt="unnamed (4)" src="https://github.com/user-attachments/assets/60c69256-10be-4422-8864-525b146d174f" />
