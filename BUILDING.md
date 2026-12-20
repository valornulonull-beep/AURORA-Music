# Compilação

O projeto usa Android SDK 35, JDK 17, Gradle 8.11.1 e Chaquopy 17.2.0. O Android mínimo configurado é API 26. A compilação Python requer wheels Android compatíveis com Python 3.14 para as arquiteturas configuradas.

1. Instale o JDK e o Android SDK e configure o ambiente para que o Gradle encontre o SDK.
2. Obtenha os wheels Android de wreq 0.12.3 compatíveis com Python 3.14 para ARM64 e x86_64. O notebook de compilação v0.6.3 descreve a preparação desses arquivos em `app/chaquopy-wheels/`.
3. Na raiz do projeto, com Gradle 8.11.1 disponível, execute `gradle :app:assembleDebug`.
4. Para uma compilação de distribuição, configure a assinatura localmente e execute `gradle :app:assembleRelease`. Mantenha o material de assinatura privado e fora do repositório.

O ZIP recebido inclui as propriedades do Gradle Wrapper, mas não inclui o executável nem o JAR do wrapper. Os comandos acima usam uma instalação local do Gradle.

A compilação e a instalação em dispositivo não foram verificadas nesta etapa da documentação.

## Versão 0.6.5

O notebook anterior contém verificações específicas da versão 0.6.3 e precisa ser atualizado antes de ser usado com esta versão. O código-fonte deste pacote já está identificado como 0.6.5.
