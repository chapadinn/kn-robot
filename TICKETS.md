# Atendimento Nout — tickets e históricos no site

O KN-Robot é o bot independente de atendimento do Discord da rede. A vinculação Minecraft continua no KN-Discord. O painel segue a referência enviada: embed com título, descrição, rodapé e botão **Abra um ticket**. A pessoa escolhe uma categoria e preenche assunto, descrição e nickname opcional; o bot cria um canal privado.

## Preparar o bot

Configure token, guild-id e MySQL conforme o README:

1. No Discord Developer Portal → Bot, habilite **Message Content Intent**. Isso é necessário para preservar o texto das mensagens no histórico HTML. Habilite também **Server Members Intent** para boas-vindas e cargo automático. Presence Intent não é necessário.
2. Convide o bot com escopos `bot` e `applications.commands`.
3. Nas categorias de destino, conceda ao bot: Ver canais, Gerenciar canais, Gerenciar permissões, Enviar mensagens, Ler histórico, Inserir links e Anexar arquivos.
4. Crie um canal privado de registros, acessível apenas à equipe autorizada e ao bot. O bot precisa enviar embeds/arquivos e ler o histórico nele. `@everyone` não deve conseguir ver esse canal.
5. Execute o JAR do KN-Robot fora do Minecraft. Mantenha somente uma instância do bot.

Não precisa dar Administrador ao bot. Administradores humanos do Discord sempre conseguem acessar canais privados; os tickets não contornam essa regra da plataforma.

## Configurar o primeiro painel pelo Discord

Os comandos de configuração exigem **Gerenciar servidor**, tanto na visibilidade padrão do comando quanto na verificação de cada execução.

Exemplo com os canais e cargos reais escolhidos no seletor do Discord:

```text
/ticketconfig painel painel:suporte
/ticketconfig configurar painel:suporte logs:#registros-tickets site:https://SEU-DOMINIO limite:1 intervalo:120 vinculado:false
/ticketconfig categoria painel:suporte id:duvidas nome:Dúvidas destino:ATENDIMENTOS cargo:@Suporte descricao:Ajuda para começar a jogar
/ticketconfig categoria painel:suporte id:compras nome:Compras destino:COMPRAS cargo:@Loja descricao:Pagamentos, VIPs e entregas
/ticketconfig verificar painel:suporte
/ticketconfig publicar painel:suporte canal:#suporte
```

`site` recebe apenas a origem do website, sem `/tickets` ou outro caminho. Para desenvolvimento local, aceita `http://127.0.0.1:5173`; links locais só funcionam no computador que hospeda o site. Para a comunidade, use o domínio público HTTPS que chega à API Node do website.

Comandos de personalização:

```text
/ticketconfig editar painel:suporte titulo:Está com alguma dúvida, fale com nosso suporte já.
/ticketconfig editar painel:suporte cor:#68F4E2 botao:Abra um ticket
/ticketconfig editar painel:suporte descricao:Primeira linha\n\nSegunda linha
/ticketconfig editar painel:suporte rodape:A equipe Nout agradece por entrar em contato!
/ticketconfig editar painel:suporte imagem:https://SEU-DOMINIO/banner.png
/ticketconfig editar painel:suporte loja:https://SEU-DOMINIO/loja botao-loja:Visitar loja
/ticketconfig equipe painel:suporte categoria:compras cargo:@Administradores acao:adicionar
/ticketconfig configurar painel:suporte ativo:false
/ticketconfig listar
```

- `editar`: título, descrição, cor, botão, rodapé, imagem e miniatura. `imagem:remover` ou `miniatura:remover` limpa a imagem. O painel já publicado é atualizado.
- `loja` adiciona um botão de link ao lado de **Abra um ticket**. O texto padrão é **Loja do servidor** e pode ser alterado em `botao-loja`. Use `loja:remover` para ocultá-lo.
- `configurar`: canal privado de registros, URL do site, limite de tickets simultâneos de 1 a 5 por pessoa/painel, intervalo de 10 a 3600 segundos, requisito de conta vinculada e pausa de novas aberturas.
- `categoria`: cria/atualiza a opção, categoria Discord de destino e cargo de suporte. `equipe` adiciona/remove outros cargos, até 10 por opção.
- `remover-categoria`: remove uma opção do seletor, preservando os tickets que já existem.
- `publicar`: cria o painel; no mesmo canal, atualiza a mensagem. Ao mover para outro canal, o painel anterior fica inativo.
- `verificar`: confere categorias, cargos e permissões. Não testa as credenciais do site nem a disponibilidade pública do domínio.

São permitidos até 20 painéis e 25 categorias por painel. O intervalo entre novas aberturas considera a última abertura da pessoa, inclusive em outro painel. Pausar o painel não interrompe atendimentos existentes.

## Operação dos tickets

| Ação | Quem pode usar |
|---|---|
| Abrir pelo botão e formulário | Membros da comunidade; vínculo pode ser exigido por painel |
| `/ticket info` | Autor, equipe e participantes adicionais |
| `/ticket assumir` ou botão Assumir | Equipe; uma pessoa por atendimento |
| `/ticket liberar` | Responsável atual ou gerente |
| `/ticket adicionar usuario:` e `/ticket remover usuario:` | Equipe, em ticket aberto; até 10 participantes adicionais |
| `/ticket fechar motivo:` ou botão Fechar | Autor ou equipe |
| `/ticket historico` | Autor ou equipe; prévia HTML enquanto aberto, link no site depois de fechado |
| `/ticket reabrir` | Equipe |
| `/ticket excluir` | Equipe, somente fechado e com histórico salvo; pede confirmação |
| `/ticket reparar logs:` | Gerentes; restaura controles e retoma operações pendentes, permitindo trocar um canal de registros removido |
| `/ticket ajuda` | Membros da comunidade |

Os canais não herdam permissões públicas da categoria: o bot limpa as permissões herdadas e permite apenas autor, equipe, participantes e bot. Threads ficam bloqueadas para evitar conversas fora do registro. O fechamento deixa a conversa em modo de leitura. Alterações na configuração de equipe/canal de registros afetam novos tickets; os antigos preservam sua configuração original. O cargo de suporte precisa continuar existindo para manter acesso.

O pedido de abertura é reservado no MySQL antes de criar o canal. Transações impedem aberturas simultâneas acima do limite. Os botões continuam funcionando após reiniciar o bot.

## Histórico HTML com a identidade do site

- Página própria NOUT MC: fundo escuro, laranja/dourado, logo real do website, dados do atendimento, motivo/responsável pelo encerramento e mensagens em ordem cronológica.
- A cópia HTML inclui a logo embutida e funciona como arquivo independente. A página servida no domínio aplica as cores atuais salvas no painel do site.
- No fechamento, o HTML é guardado no MySQL, anexado ao canal privado de registros e disponibilizado por um link `/tickets/<token-aleatorio>`. O bot também tenta enviar o link no privado do autor; mensagens privadas bloqueadas não impedem o fechamento.
- O token contém 32 bytes aleatórios e não usa o número sequencial do ticket. Não há índice público nem busca por número. **Quem possui o link consegue ler a conversa**; compartilhe apenas com pessoas autorizadas.
- A página envia `no-store`, `noindex` e `no-referrer`, e bloqueia scripts e frames. Todo conteúdo da conversa é escapado antes de virar HTML.
- O link responde somente quando o ticket está fechado, em exclusão ou excluído. Ao reabrir, o link fica indisponível até o próximo encerramento, quando o conteúdo é atualizado mantendo o mesmo endereço.
- O canal só pode ser excluído depois de o histórico estar salvo e publicado nos registros. Antes de excluir, o bot atualiza o HTML com mensagens administrativas finais. Excluir o canal não apaga o banco nem o histórico.
- Acrescente `?baixar=1` ao link para baixar a página como HTML.

Anexos são registrados por links do Discord, que podem expirar; o bot não copia os arquivos anexados. Mensagens apagadas antes da exportação não podem ser recuperadas. O limite é 10.000 mensagens e 4 MB de HTML por atendimento. Acima disso, o fechamento/exclusão é interrompido e o canal permanece preservado para exportação pela equipe. Não há exclusão automática por tempo.

### Conectar o website

A API de `kn-website-mine` inclui a rota `/tickets/:token`. Ela lê as tabelas de tickets no banco do plugin. Por padrão, usa os mesmos host/porta/usuário/senha MySQL do site e o banco `kn_discord`. Se forem diferentes, defina no `.env` do **website**:

```dotenv
TICKET_DB_NAME=kn_discord
TICKET_DB_HOST=127.0.0.1
TICKET_DB_PORT=3306
TICKET_DB_USER=usuario_de_leitura
TICKET_DB_PASSWORD=senha_de_leitura
TICKET_DB_SSL=false
```

Idealmente, essa conta tem apenas SELECT em `kn_dc_tickets` e `kn_dc_ticket_transcripts`. Para MySQL remoto com TLS, `TICKET_DB_SSL=true` exige certificado válido. Não exponha a porta do MySQL para a comunidade; o navegador acessa apenas a API do site. Se usar proxy/túnel, encaminhe `/tickets` à API Node, além das rotas existentes. O Vite já encaminha `/tickets` em desenvolvimento.

Reinicie a API do website após atualizar seus arquivos e variáveis. Sem o banco/tabelas disponíveis, a rota retorna indisponibilidade sem expor credenciais. O bot preserva os dados independentemente da disponibilidade temporária do website; o link volta a funcionar quando o site consegue ler o banco.

## Falhas e recuperação

Estados persistidos: `creating`, `open`, `closing`, `closed`, `reopening`, `deleting`, `deleted` e `failed`. Há uma conferência automática a cada minuto para retomar operações iniciadas. Se a criação de canal foi aceita mas a resposta se perdeu, o bot procura o marcador do ticket no tópico e recupera o canal. Não remova manualmente esse marcador. Uma abertura sem canal identificado por mais de dez minutos é marcada como falha para liberar o limite do usuário.

Se faltarem permissões, arquivos ou banco, o bot preserva o canal e tenta novamente. Corrija as permissões e use `/ticket reparar` se necessário. Se o canal privado de registros foi removido, `/ticket reparar logs:#novo-canal` redireciona aquele atendimento. Os registros de ações ficam em `kn_dc_ticket_events`. Na rara perda de confirmação do envio de um registro ao Discord, uma nova tentativa pode gerar um registro duplicado; o ticket, a conversa e o token permanecem únicos no banco.

Faça backup das tabelas `kn_dc_ticket_*` e `kn_dc_tickets`. Elas contêm conversas privadas. Não publique dumps nem tokens de histórico em repositórios.

## Validação

`gradle test jar` no plugin e `node --test server/test/ticket-transcripts.test.js` no website. Há testes de concorrência, idempotência, limites, estados, papéis de acesso, geração de token, HTML escapado, marca Nout, cabeçalhos da página e aplicação das cores do site. A prévia com dados fictícios fica em `build/preview/nout-ticket-1042.html` após os testes.

A validação com canais/cargos reais exige token e Discord configurados. Roteiro: publicar painel → abrir como jogador → tentar abrir outro → assumir como equipe → adicionar/remover participante → fechar → abrir link no site → reabrir → fechar → excluir e conferir que o link continua disponível.

## Emojis nas categorias

Use `/ticketconfig emoji painel:suporte categoria:compras emoji:🛒` para alterar somente o emoji. Também é possível informar `emoji` ao criar ou atualizar com `/ticketconfig categoria`. Aceita emojis Unicode e personalizados no formato `<:nome:ID>` ou `<a:nome:ID>` (animados). O bot precisa ter acesso ao emoji personalizado e às permissões necessárias para usá-lo.

Para retirar, use `emoji:remover`. Omitir o campo ao atualizar uma categoria preserva o emoji atual. Abra novamente o seletor para ver a alteração. A atualização adiciona automaticamente a coluna ao banco, preservando categorias existentes.
