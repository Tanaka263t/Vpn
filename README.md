# SSH Setup

Android VPN client with a persistent foreground tunnel, connection logs, and live
device throughput history. SSH over TLS, VMess, VLESS, and full Xray JSON profiles
are supported; VMess/VLESS profiles can be pasted as share links or loaded from a
file. Custom JSON must be an Xray-core configuration with at least one outbound
and can be used for other Xray protocols such as Trojan or Shadowsocks.

The APK build workflow fetches the tun2socks native engine and builds Xray Core
for `arm64-v8a` and `armeabi-v7a`. The app supports Android 8.0 (API 26) and
newer. The highest observed throughput and its local time, along with connection
logs, are saved on-device. Third-party license notices are included in the APK
under `assets/licenses`. Xray Core is built from
[v1.8.11](https://github.com/XTLS/Xray-core/tree/v1.8.11).

To build, push to GitHub or run **Build APK** from Actions, then download the
`SSH-VPN-apk` artifact.