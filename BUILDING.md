# Compilação

## Ambiente obrigatório

- JDK 17.
- Android SDK 35.
- Gradle 8.11.1.
- **Python 3.14 no computador de compilação** (`python3.14` no PATH).
- Acesso à internet na primeira compilação para baixar dependências e os wheels Android de `wreq`.

O projeto usa Chaquopy 17.2.0 com Python 3.14. A versão major/minor do Python no computador de compilação precisa corresponder à versão Python embutida no APK. Não basta ter qualquer Python 3 instalado.

## Debug

Na raiz do repositório:

```bash
python3.14 --version
gradle --version
gradle :app:assembleDebug
```

Durante a compilação, o Gradle prepara os wheels Android de `wreq` para ARM64 e x86_64, confere os SHA-256 de origem e só então deixa o Chaquopy gerar/instalar os requisitos. Não copie wheels de outra arquitetura ou versão Python.

## Release

Configure a assinatura apenas localmente, em `keystore.properties` e no arquivo de keystore correspondente. Esses arquivos são ignorados pelo Git e **não devem ser enviados ao repositório, notebook, ZIP público ou artefato de CI**.

Depois execute:

```bash
bash build_apk.sh
```

O script lê `versionName` diretamente de `app/build.gradle.kts`, compila o APK Release, valida que o APK existe e cria os arquivos de partes e SHA-256 com o mesmo número de versão. Ele não inventa nem fixa o nome 0.6.5.

## Validação automatizada

O workflow `Android CI` executa os testes Python offline e compila `assembleDebug` em JDK 17, Android SDK 35 e Python 3.14. Isso valida dependências e compilação, mas não substitui testes de download em aparelho físico.

## Limitações de serviço

O executável yt-dlp é atualizado pela biblioteca Android. A biblioteca 0.18.1 injeta QuickJS; o executável oficial zipimport inclui os scripts EJS. Ainda assim, mudanças do YouTube, verificações de acesso, limites de rede e indisponibilidade de conteúdo podem impedir consultas específicas. Uma compilação verde não garante disponibilidade contínua do serviço.
