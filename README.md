# 🎵 AURORA Music

![AURORA Music, biblioteca musical para Android](banner.svg)

**Sua biblioteca de música local no Android.**

Organize suas faixas, monte playlists e ouça em segundo plano. O AURORA reúne ferramentas para cuidar da sua coleção e reproduzir arquivos de áudio no celular.

**Android** · **Versão oficial/recomendada: 0.6.5**

> **Aviso importante — importação do Spotify indisponível:** na versão 0.6.5, a importação de músicas e playlists do Spotify não está funcionando. Não conte com o AURORA para importar conteúdo do Spotify nesta versão.

> **Versão 0.6.6 — teste com falhas críticas:** foram relatadas falhas de importação em todas as fontes testadas: Spotify, YouTube e YouTube Music. A 0.6.6 não deve ser considerada estável nem recomendada para uso. Consulte o [histórico de atualizações](CHANGELOG.md).

A classificação acima registra o estado informado nos testes de uso. Ela não significa que os problemas foram corrigidos nem substitui uma validação técnica independente.

## ✨ O que você pode fazer

- **Ouvir** · Controle a fila, reproduza em segundo plano, ajuste o equalizador e programe um temporizador.
- **Organizar** · Marque favoritas, consulte o histórico, busque por artista ou álbum e crie playlists inteligentes.
- **Personalizar** · Escolha o tema, a cor de destaque e capas para playlists.
- **Cuidar da coleção** · Identifique arquivos duplicados e edite informações das faixas. A gravação de tags é tentada em MP3; nos demais formatos, as alterações ficam no aplicativo.
- **Acompanhar letras** · Importe arquivos LRC sincronizados ou TXT.
- **Exportar** · Salve músicas e playlists em uma pasta escolhida ou compartilhe uma playlist em ZIP quando tiver autorização para redistribuir os áudios.

O fade disponível faz a saída e a entrada das faixas em sequência. A sobreposição de músicas ainda não está implementada. O equalizador depende do aparelho.

## 🔗 Importação

**Spotify:** a integração foi planejada para consultar metadados públicos de faixas, álbuns e playlists; o áudio não é obtido do Spotify. Porém, a importação de músicas e playlists está reportada como não funcional na versão 0.6.5. Na 0.6.6, também há falhas reportadas.

**YouTube e YouTube Music:** na 0.6.6, há relatos de que as importações não iniciam/concluem. Na 0.6.5, uma captura de tela registra falha ao iniciar o Python interno do motor de mídia para um link do YouTube Music.

Revise a seleção e salve apenas conteúdo que você tem direito de obter. A opção de dados móveis fica desativada por padrão.

## 📱 Imagens

As capturas de tela ainda não estão disponíveis nesta versão da documentação. Quando houver imagens reais do aplicativo, elas poderão ser incluídas aqui com texto alternativo.

## 🚀 Instalar e usar

A **0.6.5 é a versão oficial/recomendada do projeto neste momento**, com a limitação explícita de que Spotify não funciona. A **0.6.6 é uma versão de teste com falhas críticas relatadas** e não é recomendada para uso. Antes de instalar, confira a seção [Releases](https://github.com/valornulonull-beep/AURORA-Music/releases) e leia o aviso da versão correspondente. Não considere um APK de teste como versão estável.

O projeto exige Android 8.0 ou superior e foi configurado para ARM64 e x86_64. A compatibilidade real depende do dispositivo e da validação do APK.

## 🛠️ Código-fonte e compilação

O código está na pasta `app/`, com interface Android em Kotlin e componentes Python. Veja [como compilar](BUILDING.md) e [como localizar o código de cada versão](SOURCE_CODE.md).

## 📖 Código aberto

O código original do AURORA é oferecido sob a GNU GPL versão 3 ou posterior, na medida dos direitos detidos pelos respectivos titulares. O arquivo [LICENSE](LICENSE) contém o texto da GPLv3. Veja [aviso de licença](LICENSE_NOTICE.md).

Quando a licença for adotada, ela permitirá usar, estudar, modificar e redistribuir o código conforme seus termos. Ao distribuir versões cobertas, preserve os avisos e disponibilize o código-fonte correspondente nas condições da licença.

Consulte [licenças de terceiros](THIRD_PARTY_NOTICES.md) e [a explicação sobre versões modificadas](CONTRIBUTING.md).

## 🤝 Contribuir

Sugestões, correções e melhorias de documentação são bem-vindas. Leia o [guia de contribuição](CONTRIBUTING.md) para preparar uma alteração. Versões modificadas devem ser identificadas como tal.

## 🔒 Privacidade e relatos

Consulte [privacidade e relatos](SECURITY.md) para conhecer os limites documentados e a situação do canal de contato. Evite incluir dados pessoais em relatos públicos.

## 🏷️ Versões e novidades

- **0.6.5 — oficial/recomendada:** Spotify não funcional; demais recursos devem ser avaliados conforme os testes disponíveis.
- **0.6.6 — teste/não recomendada:** falhas relatadas em Spotify, YouTube e YouTube Music.

Consulte o [histórico](CHANGELOG.md) para os detalhes e limitações conhecidos. A indicação de versão recomendada descreve o estado do projeto e não comprova, por si só, a existência de um APK oficial publicado.

## ❓ Perguntas frequentes

**O AURORA importa músicas ou playlists do Spotify?**  
Não no estado atual conhecido. Na 0.6.5, a importação está reportada como não funcional. A 0.6.6 também apresenta falhas.

**A 0.6.6 é recomendada?**  
Não. É uma versão de teste com falhas reportadas nas importações do Spotify, YouTube e YouTube Music.

**Posso modificar e compartilhar o aplicativo?**  
As condições dependem das licenças aplicáveis. Consulte [LICENSE](LICENSE) e [avisos de terceiros](THIRD_PARTY_NOTICES.md). Componentes de terceiros mantêm suas licenças.

**Onde encontro o código de uma versão?**  
Procure a tag indicada na release e abra os arquivos dessa tag. Veja [Código-fonte por versão](SOURCE_CODE.md).

**As letras aparecem automaticamente?**  
É possível importar arquivos locais LRC ou TXT. A busca automática de letras não está disponível.

## 💜 Créditos

Agradecemos aos projetos de software livre utilizados pelo AURORA e às pessoas que contribuem com melhorias. Os componentes e suas licenças estão listados em [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
