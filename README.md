# FluidSynth Personalizado

Sintetizador SoundFont (FluidSynth 2.6.3) para Android, controlado por outro app via MIDI.

- **Porta MIDI IN "FluidSynth Personalizado"**: o Android anuncia a porta para todos os apps desde que este app
  está instalado (não precisa abrir nem "ligar" nada). Quando um app MIDI abre a porta, o sistema inicia o
  serviço, o áudio liga sozinho e a tela mostra "App MIDI conectado".
- Importa vários `.sf2` / `.sf3`; escolhe SoundFont + instrumento para cada um dos 16 canais MIDI
- Reverb global: liga/desliga, sala, amortecimento, largura, nível e envio (CC 91) nos 16 canais
- Tudo (SoundFonts, canais, reverb, volume) fica salvo

## Gerar o APK
Suba o projeto (com a pasta `.github`) para um repositório **privado** no GitHub; a aba Actions gera o APK
(artifact `INSTALADOR`). A assinatura usa `app/chave.keystore`, então cada APK novo instala por cima do anterior.

## Notas
- Canal 10 (índice 9): escolha um preset de banco 128 (kit de bateria).
- Program Change recebido troca o programa dentro do SoundFont escolhido no canal.
- Mudou o que o app anuncia (nome/porta)? Alguns apps só releem a lista de dispositivos MIDI ao reabrir.
