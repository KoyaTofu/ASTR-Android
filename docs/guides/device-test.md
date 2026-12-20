# 実機で試す

PR ごとに CI が作るデバッグ版の APK を、スマホに入れて試す手順です。ログを見たいときだけ、Android Studio を使います。

## 目次

- [1. APK を入れる](#1-apk-を入れる)
- [2. 署名の鍵をそろえる](#2-署名の鍵をそろえる)

## 1. APK を入れる

1. スマホのブラウザで PR を開き、「Checks」から CI の実行を開く。
2. 下の「Artifacts」にある `astr-debug-apk` を落とす。zip で落ちるので、ファイルアプリで展開する。
3. `app-debug.apk` を開いてインストールする。初回は、ブラウザかファイルアプリに「不明なアプリのインストール」を許可する。

APK は 14 日で消えます。古い PR を試すときは、CI を実行し直します。

## 2. 署名の鍵をそろえる

APK は、デバッグ用の鍵で署名されます。鍵が前と違うと上書きできず、入れ直すとアプリのデータ（API キーや議事録）が消えます。

鍵をそろえるには、リポジトリの Secret `DEBUG_KEYSTORE_BASE64` に、デバッグ用の鍵を Base64 にした文字を入れます。Secret がないときは、CI の実行ごとに別の鍵になります。

1. パソコンで鍵を作る。`keytool -genkeypair -v -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"`
2. Base64 にする。`base64 -w0 debug.keystore`（macOS は `base64 -i debug.keystore`）
3. GitHub のリポジトリの「Settings」→「Secrets and variables」→「Actions」で、`DEBUG_KEYSTORE_BASE64` に貼る。

- この鍵はデバッグ版だけに使います。ストアに出す版の鍵とは別にします。
- `debug.keystore` はリポジトリに入れません。
