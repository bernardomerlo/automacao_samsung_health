# automacao_samsung_health (HealthSync)

Aplicativo Android minimalista em Kotlin que lê registros de **Sono** (incluindo `Sleep Score`) e **Exercícios** do **Samsung Health** via **Samsung Health Data SDK** e envia novos registros via HTTP `POST` (JSON) para um endpoint REST configurável.

## Pré-requisito Manual (Antes de compilar)

1. Baixe o **Samsung Health Data SDK** (`samsung-health-data-api-*.aar`, ex: `samsung-health-data-api-1.0.0.aar` ou `1.1.0.aar`) no portal **Samsung Developers**.
2. Copie o arquivo `.aar` para `app/libs/`.
3. Abra o projeto no **Android Studio** (com Android SDK API 35 instalado) ou execute `./gradlew assembleDebug` / `gradle test` em um ambiente com o Android SDK configurado.

## Estrutura do Projeto

- `app/src/main/java/com/seuapp/healthsync/SyncModels.kt` — Data classes do payload JSON (`SleepPayload`, `ExercisePayload`, `SyncBatchPayload`).
- `app/src/main/java/com/seuapp/healthsync/SyncPrefs.kt` — Persistência em `SharedPreferences` (URL, header, timestamp do último sync, últimos 200 UIDs enviados e log de status).
- `app/src/main/java/com/seuapp/healthsync/ApiClient.kt` — Cliente OkHttp com timeout de 15s e envio `POST` JSON.
- `app/src/main/java/com/seuapp/healthsync/HealthDataRepository.kt` — Integração com `HealthDataService` (`DataTypes.SLEEP` e `DataTypes.EXERCISE`).
- `app/src/main/java/com/seuapp/healthsync/HealthSyncWorker.kt` — `CoroutineWorker` com janela de busca de 3 dias (ou `lastSync - 24h`), deduplicação por UID e retry exponencial em erros de rede/5xx.
- `app/src/main/java/com/seuapp/healthsync/MainActivity.kt` — Tela única para permissões, configuração de URL/Auth Header, sync manual e switch de sync periódico (1h).

## Contrato JSON do `POST`

```json
{
  "device": "android-samsung-health",
  "syncedAt": "2026-11-27T11:00:00Z",
  "sleeps": [
    {
      "uid": "string-id-unico-samsung",
      "startTime": "2026-11-26T23:30:00Z",
      "endTime": "2026-11-27T07:15:00Z",
      "durationMinutes": 465,
      "sleepScore": 84
    }
  ],
  "exercises": [
    {
      "uid": "string-id-unico-samsung",
      "exerciseType": "RUNNING",
      "startTime": "2026-11-27T07:40:00Z",
      "endTime": "2026-11-27T08:25:00Z",
      "durationMinutes": 45,
      "caloriesKcal": 420.5,
      "distanceMeters": 5200.0
    }
  ]
}
```

## Checklist Pós-Instalação no Celular

- No **Samsung Health**, confirmar que o **Modo de desenvolvedor** continua ativado (necessário enquanto o app não for aprovado como parceiro oficial).
- Em **Configurações do Android → Aplicativos → HealthSync → Bateria**, marcar como **Irrestrito** para que o `WorkManager` execute periodicamente em segundo plano na One UI.
