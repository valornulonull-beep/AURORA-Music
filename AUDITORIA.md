# Auditoria técnica — AURORA Music 0.6.7-beta

**Código em revisão:** `versionCode=17`, `versionName=0.6.7-beta`.
**Branch:** `beta/0.6.7-spotify-import-fix`.
**Base:** PR #2, branch `fix/youtube-bot-check-diagnostic`.
**Estado:** alteração em revisão; build e testes desta branch ainda precisam ser executados.
**Data:** 21/12/2026.

## Alteração específica da beta

- A prévia Spotify já resolve os metadados para mostrar a seleção de faixas.
- Antes, o Worker consultava o Spotify novamente após a confirmação, repetindo uma operação de rede e podendo receber uma resposta diferente ou limitada.
- Agora, a prévia salva o JSON de metadados públicos no arquivo temporário privado da tarefa; o Worker reutiliza esse snapshot e só consulta o Spotify novamente quando o usuário escolhe importar o link completo sem prévia.
- A alteração evita uma requisição redundante, mas não corrige por si só falhas que ocorram já na primeira consulta do Spotify.
- O JSON temporário é removido no bloco `finally` do Worker. Nenhum token, cookie, senha ou credencial é armazenado.

## Limites atuais da beta

- Não foi realizado teste real do Spotify/YouTube a partir do APK.
- Não foi realizado teste em aparelho Android físico.
- A compatibilidade do motor com o YouTube depende das respostas do serviço e da atualização do yt-dlp; desafios de identidade não são contornados.
- A compilação CI e os testes offline são gates necessários, não prova de funcionamento de rede ou de downloads reais.

> **Estado da validação:** os 46 testes offline, a compilação sintática Python e `bash -n build_apk.sh` passaram na CI para este commit. A tarefa `:app:assembleDebug` ainda estava em andamento na última consulta. Não há APK Release, nem teste em aparelho físico concluído.

## Auditoria 1 — diagnóstico e correções

Foram identificados e corrigidos:
- A documentação permitia qualquer Python 3, embora o Chaquopy esteja configurado para Python 3.14. O build agora declara `buildPython("python3.14")` e o guia exige a mesma versão no host.
- Os wheels Android de `wreq` eram preparados antes das tarefas de instalação, mas não explicitamente antes da geração dos requisitos. O hook agora cobre tarefas `generate...` e `install...` de `PythonRequirements`.
- `build_apk.sh` nomeava o artefato como 0.6.5, apesar do Gradle declarar 0.6.6. O script agora lê `versionName` do Gradle e verifica se o APK foi produzido.
- Não havia CI de build Android. Foi criado o workflow `Android CI`, com JDK 17, Python 3.14, Android SDK 35, testes offline, compileall, verificação shell e `assembleDebug`.
- O setup antigo do SDK tentava instalar o pacote removido `tools`. O workflow migrou para `android-actions/setup-android@v4` e solicita apenas `platform-tools`, instalando depois plataforma e build-tools necessários.
- Um teste estático estava com nome/mensagem desatualizados; foi alinhado ao comportamento atual do diálogo e à preservação do fallback de link completo.

## Auditoria 2 — revisão após as correções

A segunda passada releu o Gradle, o script de build, o workflow, o guia e os contratos de teste:
- Python host/runtime: declarado como 3.14 nos dois lados.
- Preparação dos wheels: dependência explícita para as tarefas de geração e instalação.
- Empacotamento: usa o número de versão do Gradle, sem nome fixo 0.6.5.
- CI: configuração do SDK e Gradle passou; os 46 testes offline passaram; `compileall` passou; `bash -n` passou.
- A compilação Android Debug é o único passo de CI ainda não concluído no último estado consultado.

## Limites da conclusão

Esta auditoria **não atribui 99% de probabilidade de funcionamento**. Não há base estatística para esse número. Ainda faltam:
- Resultado verde de `:app:assembleDebug` e verificação do APK/artefato.
- Instalação e teste em pelo menos um dispositivo ARM64 real.
- Teste de YouTube e YouTube Music com o mesmo URL que falhou, comparando prévia e download.
- Teste de Spotify: metadados de playlist longa, seleção de faixas, correspondência YouTube Music e filtro Creative Commons.
- Testes de cancelamento, retomada, rede instável, dois downloads simultâneos, armazenamento livre, reinício do app e preservação da biblioteca.
- Testes de playback, notificação, equalizador e exportação SAF em aparelhos diferentes.

Uma CI verde prova que o código compila no ambiente usado; não prova disponibilidade contínua do YouTube, Spotify, redes móveis ou APIs de terceiros. A mensagem `Sign in to confirm you're not a bot` é uma resposta do YouTube e não deve ser considerada resolvida por mera atualização do executável.

O filtro Creative Commons permanece ativo por padrão. Faixas sem licença identificada podem ser recusadas, mesmo quando outro cliente yt-dlp lista seus formatos. Isso é uma diferença deliberada de política do aplicativo, não evidência isolada de falha técnica.

## Status de publicação

As alterações permanecem nesta branch e no PR #2 em revisão. A `main`, a Release oficial e os APKs publicados não foram substituídos. O workflow atual só gera APK Debug; não publica Release nem usa chaves de assinatura.

---


Esta auditoria separa integrações presentes no código, testes offline e validações que dependem do ambiente Android. Não presume build nem execução em aparelho.

## Correção Spotify

- Removida a cadeia anterior `SpotipyFree → SpotAPI 1.x → curl_cffi/CFFI/PyMongo/Redis`, que exigia dependências ausentes e wheels Android incompatíveis.
- A leitura pública de playlists, álbuns e faixas usa `spotapi==2.1.3`; a camada HTTP usa `wreq==0.12.3`; a busca de correspondências no YouTube Music usa `ytmusicapi==1.12.4`.
- `SpotAPI 2` tem API assíncrona. O adaptador usa o gerenciador de contexto `Catalogue` recomendado pela biblioteca, uma única sessão HTTP por leitura para reutilizar conexão entre metadados e paginação; preserva a ordem e as ocorrências duplicadas das playlists, filtra episódios e mantém a posição original de cada faixa.
- O notebook baixa os wheels `wreq` cp314-abi3 para Android ARM64 e x86_64 e verifica SHA-256 antes de copiar para `app/chaquopy-wheels/`. O Gradle usa `--find-links` e `--no-deps` para instalar o conjunto explícito, sem puxar extras de terminal ou interface gráfica.
- O Python embarcado é 3.14 e o Chaquopy é 17.2.0. A validação antecipada importa primeiro `wreq` e depois `spotapi`, `ytmusicapi`, `requests` e `mutagen`, identificando também a dependência HTTP de base se estiver ausente. As versões de Requests e seus quatro transitivos estão fixadas explicitamente porque o pip usa `--no-deps`.
- O bridge Kotlin serializa as chamadas ao runtime Python. O preview e o Worker executam no contexto IO; as operações de áudio não bloqueiam a thread Compose.
- O leitor SpotAPI usa endpoints web públicos não oficiais. Não acessa playlists privadas, não autentica uma conta, não toca nem baixa áudio do Spotify; o comportamento pode mudar caso o Spotify altere seus endpoints.

## Concorrência e qualidade dos downloads

- Na importação Spotify, a consulta de metadados e a busca de correspondências são sequenciais para limitar chamadas externas e evitar concorrência no cliente Python compartilhado.
- Até duas faixas podem ser baixadas simultaneamente em `Dispatchers.IO`. Um `Semaphore(2)` global limita também o paralelismo entre diferentes tarefas WorkManager.
- Cada playlist mantém no máximo duas coroutines pendentes; não acumula uma fila ilimitada de tarefas para playlists grandes.
- IDs de processo/arquivo são individuais, o Worker verifica cancelamento e os resultados de cada faixa são contabilizados separadamente.
- `--audio-quality 0` foi mantido; não há redução deliberada da qualidade para obter paralelismo.
- O limite de duas faixas simultâneas aplica-se a playlists Spotify. O fluxo de playlists ou links individuais do YouTube continua no processo nativo único do yt-dlp.
- O filtro Creative Commons continua ativado por padrão. Outros links só devem ser permitidos quando o usuário tem direito de salvar o conteúdo.

## Matriz das 19 melhorias do app

| # | Recurso | Estado | Limite conhecido |
|---:|---|---|---|
| 1 | Fila inteligente | Integrada | Adicionar, tocar diretamente, reordenar e remover. |
| 2 | Letras | Parcial | Importação manual LRC/TXT local; sem busca automática. |
| 3 | Equalizador | Integrado | API nativa; suporte/faixa dependem do aparelho. |
| 4 | Temporizador | Integrado | 1–720 minutos; cancelável. |
| 5 | Gapless/crossfade | Parcial | Fade de saída/entrada, sem sobreposição; não é crossfade verdadeiro. |
| 6 | Favoritas | Integrado | Botão Gostei persiste e alimenta a Biblioteca. |
| 7 | Histórico | Integrado | Até 100 faixas e tempo ouvido por faixa. |
| 8 | Temas | Integrado | Escuro, claro, sistema e quatro cores de destaque. |
| 9 | Filtros/ordenação | Integrado | Busca, filtros de artista/álbum/gênero e ordenação. |
| 10 | Playlists automáticas | Integrado | Favoritas, recentes, mais ouvidas, artista e gênero. |
| 11 | Detector de duplicatas | Integrado | SHA-256, confirmação e preservação da faixa atual. |
| 12 | Editor de metadados | Parcial | Overrides no app; tentativa de gravação ID3 em MP3. |
| 13 | Seleção antes do download | Integrado | Posição original diferencia faixas repetidas. |
| 14 | Dados móveis | Integrado | Desativados por padrão; opção explícita para liberar. |
| 15 | Capa de playlist | Integrado | Imagem escolhida pelo usuário. |
| 16 | Capa de álbum | Condicional | Embutida quando a fonte/arquivo fornece imagem compatível. |
| 17 | Compartilhar playlist | Integrado | ZIP de áudio, M3U e capa; compartilhar somente material autorizado. |
| 18 | Abrir pastas | Parcial | Exporta para pasta SAF; abertura direta varia por gerenciador. |
| 19 | Notificação abre player | Integrado no código | Requer validação em aparelho. |

## Testes automatizados executados

`python -m unittest discover -s tests -v`

- **46 testes passaram** na execução mais recente da CI deste commit: testes do adaptador Spotify/YTMusic com clientes simulados, preparação do wheel, contratos estáticos de integração Android, versão, dependências, concorrência e configurações.
- Adaptador Spotify: playlist com ordem e músicas repetidas, itens que não são faixas, playlist vazia, faixa individual, álbum, URL inválida, dependências ausentes, metadados, imagem e correspondência YTMusic forte/fraca.
- Os testes não consultam Spotify/YouTube reais nem baixam áudio.
- As verificações de dependência em teste usam importadores simulados; não provam que os wheels foram instalados dentro do Android.

Validações adicionais previstas/realizadas no pacote final:

- `py_compile`/`compileall` do Python embarcado.
- `ast.parse` de todas as células executáveis do notebook.
- Parse XML de `AndroidManifest.xml` e `res/xml/file_paths.xml`.
- `bash -n build_apk.sh`.
- Inspeção de sintaxe Kotlin com `kotlinc`, quando disponível; não substitui classpath Android/Compose/Media3.
- Integridade do ZIP e ausência de keystores/credenciais no pacote.

## Validações pendentes

- `:app:assembleDebug` ainda estava em execução na última consulta da CI; verificar o resultado final.
- `:app:assembleRelease` com Gradle, Android SDK, JDK e wheels Chaquopy em ambiente de distribuição.
- Importação real de SpotAPI/wreq dentro do APK e leitura da playlist pública Projeto Sola no aparelho.
- Testes reais de preview Spotify, lista longa, busca de correspondências YTMusic e limites/rate limits dos serviços.
- Testes de dois downloads em paralelo em aparelho real, cancelamento, retomada e estabilidade térmica/memória.
- Testes físicos do equalizador, notificação, playback, metadados e SAF.

## Licenças de terceiros

SpotAPI 2.1.3 é GPL-3.0 e Mutagen é GPL-2.0-or-later. wreq é Apache-2.0 e YTMusicAPI é MIT. Os avisos e textos de licença estão incluídos em `THIRD_PARTY_NOTICES.md` e `licenses/`. Revise a compatibilidade de distribuição do aplicativo antes de publicar. Isto não substitui orientação jurídica.

## Conclusão

A correção elimina a cadeia antiga de dependências que causava os imports ausentes e reduz o download concorrente a duas faixas, preservando `--audio-quality 0`. Os testes offline passam, mas a correção ainda depende de build Release e teste real do APK; não é correto classificá-la como confirmada em dispositivo antes dessas etapas.
