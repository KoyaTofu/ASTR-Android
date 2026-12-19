# ASTR-Android

ASTR は、AI と意思疎通するための Android アプリです。名前は Artificial Symbolic Twin Relationship の略です。AI と双子のように共存する関係を意識しています。

ハンズフリーの音声でやり取りでき、必要なときは画面も使えます。スマホがスリープ中でも、声をかければ応答できることを目指しています。

- 対応 OS: Android 11（API 30）以上
- 状態: 開発初期（空の画面が表示される雛形のみ）

## ドキュメント

- [AGENTS.md](AGENTS.md): AI コーディングエージェント向けの指示（技術スタック、コマンド、規約）。`CLAUDE.md` はこれを読み込むだけです。
- [docs/architecture.md](docs/architecture.md): アプリ全体の設計（リモコンと一方通行の考え方）
- [docs/architecture-base.md](docs/architecture-base.md): 層ごとの土台クラスと、その弱点への対策
- [docs/ai-development.md](docs/ai-development.md): AI 駆動開発の進め方と根拠、今後の懸念点
- [docs/voice-wake-constraints.md](docs/voice-wake-constraints.md): 声かけで起動するための Android の制約
- `docs/specs/`: 機能ごとの仕様書
