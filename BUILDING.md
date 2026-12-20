# Compilação

Requisitos para esta versão: JDK 17, Android SDK 35, Gradle 8.11.1 e Python 3 disponível como `python3` (Linux/macOS) ou `python` (Windows). O Android mínimo é API 26.

1. Configure o Android SDK para o Gradle.
2. Na raiz, execute `gradle :app:assembleDebug`.
3. O Gradle baixa os wheels Android oficiais de wreq, confere os hashes e prepara as cópias locais antes de instalar os requisitos do Chaquopy. É necessário acesso à internet na primeira preparação.
4. Para distribuição, configure a assinatura localmente e execute `gradle :app:assembleRelease`. Mantenha as chaves privadas fora do repositório.

A versão Python do ambiente de compilação do Chaquopy deve corresponder à configurada no projeto, conforme a documentação do Chaquopy. O APK ainda precisa ser testado em Android para confirmar a importação de playlists.

## Versão 0.6.6

A preparação de wreq evita carregar o arquivo de tipos como implementação e remove a importação circular da anotação de redirecionamento. O código nativo do pacote permanece intacto.
