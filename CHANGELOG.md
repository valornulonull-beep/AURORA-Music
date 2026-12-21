# Histórico de atualizações

### 0.6.7-beta — versão de teste, NÃO ESTÁVEL

- Baseada no trabalho de correção do motor yt-dlp e do empacotamento Python/Chaquopy.
- A prévia do Spotify agora grava os metadados públicos resolvidos e entrega esse mesmo snapshot ao Worker, evitando consultar o Spotify uma segunda vez depois da seleção das faixas.
- Mantém o filtro Creative Commons ativado por padrão; não remove DRM nem contorna autenticação ou verificações do YouTube.
- **Ainda não validada em aparelho Android.** A causa-raiz da falha original de leitura do Spotify não está confirmada; esta alteração reduz uma chamada duplicada, mas não prova que a integração Spotify esteja corrigida.
- Não substituir a versão oficial 0.6.5 por esta beta até concluir testes reais.

## Estado conhecido das versões — 20/12/2026

### 0.6.5 — versão oficial/recomendada, com limitações

- A Release atualmente identificada pela tag `apk-teste` corresponde à versão 0.6.5. O título da Release deve ser renomeado para **AURORA Music 0.6.5 — oficial/recomendada (Spotify indisponível)**.
- **Spotify: NÃO FUNCIONAL.** O usuário reportou que nenhuma música ou playlist do Spotify é importada.
- Em um teste com link de playlist do Spotify, o aplicativo exibiu a mensagem de playlist privada/removida/link inválido. Como o usuário informa que os links testados são públicos e que o problema ocorre com todas as músicas e playlists, essa mensagem não confirma que o link seja realmente inválido.
- Em um teste com link do YouTube Music, o aplicativo exibiu: “Falha ao iniciar o Python interno do motor de mídia”.
- A versão 0.6.5 permanece como versão oficial/recomendada do projeto por solicitação do mantenedor, mas não deve ser anunciada como compatível com importação do Spotify.

### 0.6.6 — versão de teste, NÃO RECOMENDADA

- **Spotify: falha reportada.**
- **YouTube: falha reportada.**
- **YouTube Music: falha reportada.**
- O usuário informou que a versão 0.6.6 não baixa conteúdo de nenhuma das três fontes.
- Esta versão deve permanecer identificada como teste/pré-lançamento até que as falhas sejam investigadas e os fluxos sejam validados em aparelho Android.

## Histórico técnico anterior

### 0.6.6 — tentativa de correção de empacotamento

- Preparação dos wheels Android de wreq com correção da importação da anotação e separação do arquivo de tipos.
- A alteração de empacotamento não resolveu o funcionamento observado pelo usuário: os downloads continuam falhando na versão 0.6.6.

### 0.6.5 — preparação

- Adicionada a área Código aberto e licenças em Ajustes, com documentos locais e opção de baixar a fonte no GitHub.
- Adicionados os avisos de licença e os guias do projeto.

### 0.6.3

- Integração de metadados públicos do Spotify com SpotAPI.
- Seleção de faixas antes da importação e limite de dois downloads simultâneos na importação de playlists Spotify.
- Ajustes nas dependências Python usadas na compilação Android.

## Observação

Os problemas acima são relatos de testes de uso e registros de tela, não uma causa-raiz técnica confirmada. Nenhuma correção é declarada como concluída. A próxima validação deve testar separadamente: (1) leitura de metadados de uma faixa Spotify pública, (2) leitura de playlist Spotify pública, (3) importação de uma URL de vídeo do YouTube e (4) importação de uma playlist do YouTube Music, registrando logs completos e o resultado em aparelho Android.
