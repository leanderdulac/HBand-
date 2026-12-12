# Leitura e filtro do relógio (VE30) → App Paciente → Core — 11/12/2026

Android 1.8.8 (30) na data deste diagnóstico. O porte iOS 0.1.3 (28) está na seção final.

## Diagnóstico (código real)

| Problema | Relógio / SDK Veepoo 2.3.92 | App Paciente (antes) | Core |
|---|---|---|---|
| Fora do pulso | Ao vivo, o firmware marca `HeartData.heartStatus=STATE_HEART_WEAR_ERROR`, `Spo2hData.deviceState=UNPASS_WEAR` e `BpData.status=STATE_BP_WEAR_OFF`. No histórico, `OriginData.wear` (0 = fora). A detecção vem ligada por padrão (`setttingCheckWear`). | Ignorava o status ao vivo (aceitava qualquer valor na faixa). Lia `wear` do histórico só para a tela e a reconexão. **Nunca enviava `wear_status`**, então pacotes de fora do pulso subiam como medição normal e podiam ganhar o "maior FC da hora". | Já segura alerta com `wear_status=false`, mas nunca recebia o campo. O quadro de fora do pulso ainda confirmava a leitura seguinte (corrigido no PR do Core). |
| Amostra repetida | O firmware só entrega valor quando mede. | `emitRealTelemetry` reemitia FC/SpO2 antigas com **hora nova** a cada passo/temperatura, e o `IngestDeduper` liberava o mesmo valor de novo após 30 s. A PA guardada para a tela (até 1 h) ia junto, como se fosse medida de novo. O Core via isso como "confirmação" da mesma medição. | `DUPLICATE_WINDOW_SECONDS=2` só pega reenvio quase simultâneo. |
| Pressão | O VE30 estima PA pelo PPG. Modo geral `DETECT_MODEL_PUBLIC` ou modo privado (`settingDetectBP` + `BpSetting(true, sis, dia)`), calibrado com manguito. `BpData.progress` < 100 = medição em curso. | Só usava o modo geral, sem calibração. Aceitava PA parcial (sem olhar `progress`/`status`). Sem proveniência do método. | Trata a PA do relógio como medida. Agora guarda `bp_method` (só proveniência). |
| Glicose | Só em aparelhos com `bloodGlucose` (P1); a calibração (`setBloodGlucoseAdjustingData`) exige glicemia de referência. Estimativa óptica, não medição. | Fica só no aparelho, sem envio. | Só a heurística do phantom (`reliable=False`), que nunca entra na regra. Correto. |

## O que o app faz agora
- **Fora do pulso (ao vivo):** status de uso do firmware em FC/SpO2/PA descarta o valor e marca "fora do pulso" (`WatchReadingFilter`). O quadro ao vivo leva `wear_status`.
- **Fora do pulso (histórico):** com a detecção de uso ligada e suportada no relógio, um pacote `wear=0` zera FC/PA/SpO2/temperatura, mantém passos, sai com `wear_status=false` e **não vai à fila do Core**. Com a detecção desligada, `wear=0` não prova nada e o pacote segue como antes.
- **Amostra repetida:** cada medição nova marca `measurementObservedAtMs`, e o `IngestDeduper` só enfileira quando há medição nova. Atualizar passos ou temperatura não reenvia a FC antiga.
- **PA:** só aceita o resultado final (`progress` 100, status normal, sistólica > diastólica). A PA só vai ao Core no mesmo ciclo em que foi medida (3 min). A da tela não volta como medição nova. Leva `bp_method` (`ppg_public` ou `ppg_private`).
- **Calibração de PA:** "Opções do relógio" → "Pressão do relógio" → informar uma medição de aparelho de braço. O relógio passa ao modo privado quando confirma (`SETTING_PRIVATE_SUCCESS`). "Remover calibração" volta ao modelo geral.
- **Proveniência:** pacote real do relógio sai com `ingest_source=ble_hband` (antes caía em `companion_manual`, fora da revisão do piloto) e `filter_type=Raw` (o app não filtra a onda; o valor já vem calculado pelo firmware).

## Limites do hardware (não resolvidos por software)
- **PA do relógio é estimativa óptica.** Mesmo calibrada, precisa de recalibração periódica com manguito. Não substitui o aparelho de braço para diagnóstico.
- **Glicose do relógio não é glicemia.** É estimativa óptica, só em modelos com a função, e exige calibração com glicosímetro. Continua fora dos alertas.
- `wear` do histórico só vale com a detecção de uso ligada no relógio.
- A calibração de PA no VE30 real ainda não foi testada (o box não tem relógio). Validar no aparelho antes de publicar.

## iOS 0.1.3 (28)

Mesmos critérios clínicos e o mesmo payload (`wear_status`, `bp_method` `ppg_public`/`ppg_private`, `ingest_source=ble_hband`, `filter_type=Raw`, deduplicação por medição nova, PA da tela fora do ciclo de 3 min). A bateria visível (0.1.2) e a telemetria em segundo plano (0.1.1) ficam.

Diferenças do VeepooBleSDK iOS 2.2.110.15 em relação ao Android (`vpprotocol` 2.3.x):

- FC: `VPTestHeartStateNotWear = 2` (não `STATE_HEART_WEAR_ERROR`). O valor só é aceito em `Testing = 1`.
- SpO2: `VPTestOxygenStateNotWear = 2` (não `UNPASS_WEAR`). O valor só é aceito em `Testing = 1`.
- PA: não existe `STATE_BP_WEAR_OFF`. `Testing = 0` é progresso (não envia). Só entra com `Complete = 4`, progresso 100 ou ausente, e sistólica > diastólica. `TestFail = 2` descarta a leitura sem afirmar fora do pulso.
- Calibração: `veepooSDKSettingPersonalBloodWithModel` (não `settingDetectBP`). Confirmada com `settingState` 1 ou 8 e `privateMode` 1. A medição ao vivo usa `testMode` 1 só depois disso.
- Histórico: a chave do dicionário original é `wear`. A detecção ligada é `wearMonitoringState == 1` (0 sem função, 2 desligada) ou a leitura de `VPSettingWearDetection`. Sem a detecção ligada, `wear = 0` não zera o pacote.
- O iOS envia cada amostra do histórico, não o vencedor horário do Android. O pacote fora do pulso não entra na fila; os passos ficam no registro local.
- `recordLive` / `recordHistorySample` em `shared/` mudaram. Antes do archive: `./iosApp/Scripts/embed-shared.sh` no Mac.
