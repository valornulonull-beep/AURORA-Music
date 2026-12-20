# 🎵 AURORA Music

![AURORA Music, biblioteca musical para Android](banner.svg)

**Sua biblioteca de música local no Android.**

Organize suas faixas, monte playlists e ouça em segundo plano. O AURORA reúne ferramentas para cuidar da sua coleção e reproduzir arquivos de áudio no celular.

**Android** · **Versão do projeto 0.6.6**

> **Estado da versão 0.6.6** · O código inclui os recursos descritos abaixo. A compilação e os testes em aparelho ainda precisam ser confirmados. Não há APK oficial publicado por este documento.

## ✨ O que você pode fazer

- **Ouvir** · Controle a fila, reproduza em segundo plano, ajuste o equalizador e programe um temporizador.
- **Organizar** · Marque favoritas, consulte o histórico, busque por artista ou álbum e crie playlists inteligentes.
- **Personalizar** · Escolha o tema, a cor de destaque e capas para playlists.
- **Cuidar da coleção** · Identifique arquivos duplicados e edite informações das faixas. A gravação de tags é tentada em MP3; nos demais formatos, as alterações ficam no aplicativo.
- **Acompanhar letras** · Importe arquivos LRC sincronizados ou TXT.
- **Exportar** · Salve músicas e playlists em uma pasta escolhida ou compartilhe uma playlist em ZIP quando tiver autorização para redistribuir os áudios.

O fade disponível faz a saída e a entrada das faixas em sequência. A sobreposição de músicas ainda não está implementada. O equalizador depende do aparelho.

## 🔗 Importação

A integração com Spotify consulta metadados públicos de faixas, álbuns e playlists. O áudio não é obtido do Spotify. A busca de correspondências usa o YouTube Music e pode mudar conforme os serviços externos. Revise a seleção e salve apenas conteúdo que você tem direito de obter. A opção de dados móveis fica desativada por padrão.

## 📱 Imagens

As capturas de tela ainda não estão disponíveis nesta versão da documentação. Quando houver imagens reais do aplicativo, elas poderão ser incluídas aqui com texto alternativo.

## 🚀 Instalar e usar

O projeto exige Android 8.0 ou superior e foi configurado para ARM64 e x86_64. Quando uma versão oficial estiver disponível, procure o APK na seção **Releases** do repositório e confira a versão e o código-fonte correspondente. Se não houver release, consulte as instruções de compilação.

Após instalar uma versão disponibilizada pelo projeto, abra o AURORA e adicione seus arquivos de áudio. Use a Biblioteca para buscar faixas e o player para controlar a reprodução.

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

A versão descrita é **0.6.6**. Uma versão oficial deve indicar sua tag, o código correspondente e os arquivos distribuídos. Consulte o [histórico](CHANGELOG.md). A presença do número no código, por si só, não confirma uma publicação oficial. A ramificação de código é `release/0.6.6`.

## ❓ Perguntas frequentes

**O AURORA baixa áudio do Spotify?**  
Não. A integração consulta metadados públicos para ajudar a identificar faixas.

**Posso modificar e compartilhar o aplicativo?**  
As condições dependem das licenças aplicáveis. Consulte [LICENSE](LICENSE) e [avisos de terceiros](THIRD_PARTY_NOTICES.md). Componentes de terceiros mantêm suas licenças.

**Onde encontro o código de uma versão?**  
Procure a tag indicada na release e abra os arquivos dessa tag. Veja [Código-fonte por versão](SOURCE_CODE.md).

**As letras aparecem automaticamente?**  
É possível importar arquivos locais LRC ou TXT. A busca automática de letras não está disponível.

**O aplicativo funciona em qualquer aparelho?**  
A configuração atual prevê Android 8.0 ou superior em ARM64 ou x86_64. A compatibilidade real depende do dispositivo e da validação do APK.

## 💜 Créditos

Agradecemos aos projetos de software livre utilizados pelo AURORA e às pessoas que contribuem com melhorias. Os componentes e suas licenças estão listados em [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
