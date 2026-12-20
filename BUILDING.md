# Compilação

O projeto usa Android SDK 35, JDK 17, Gradle 8.11.1 e Chaquopy 17.2.0. O Android mínimo configurado é API 26. A compilação Python usa Python 3.14 e wheels Android para ARM64 e x86_64.

## Preparar as dependências Python

O AURORA usa uma variante local de wreq 0.12.3 para corrigir uma importação circular na anotação de tipo StatusCode. A alteração não modifica o código nativo nem o comportamento HTTP da biblioteca.

1. Obtenha os wheels Android originais de wreq 0.12.3 compatíveis com Python 3.14 para cada ABI suportada (arm64-v8a e x86_64).
2. Coloque os wheels originais em uma pasta temporária.
3. Para cada wheel original, execute:

   ```bash
   python tools/patch_wreq_wheel.py --input /caminho/para/wreq-0.12.3-ANDROID.whl --output-dir app/chaquopy-wheels
   ```

4. Confirme que app/chaquopy-wheels contém um wheel wreq-0.12.3+aurora1 para cada ABI configurada. Não deixe o wheel original 0.12.3 no diretório find-links, para evitar seleção ambígua.
5. O Gradle instala explicitamente wreq==0.12.3+aurora1. SpotAPI 2.1.3 declara wreq>=0.12.3,<0.13, portanto a versão local permanece dentro da faixa declarada.

O script valida a estrutura do pacote, a versão, o arquivo corrigido e os hashes do RECORD. Ele falha sem modificar o wheel se a estrutura não corresponder à esperada.

## Compilar

1. Instale o JDK e o Android SDK e configure o ambiente para que o Gradle encontre o SDK.
2. Na raiz do projeto, com Gradle 8.11.1 disponível, execute gradle :app:assembleDebug.
3. Para uma compilação de distribuição, configure a assinatura localmente e execute gradle :app:assembleRelease. Mantenha o material de assinatura privado e fora do repositório.

O ZIP de origem inclui as propriedades do Gradle Wrapper, mas não inclui o executável nem o JAR do wrapper. Os comandos acima usam uma instalação local do Gradle.

## Estado da validação

Os testes unitários do script de correção usam um wheel sintético e verificam o patch, a idempotência e a integridade do RECORD. Eles não substituem a validação com os wheels Android oficiais, uma compilação Gradle real ou um teste em dispositivo.

O notebook de compilação anteriormente identificado como 0.6.3 não foi atualizado nem validado para esta correção. Antes de utilizá-lo, adapte a etapa de preparação dos wheels conforme as instruções acima.
