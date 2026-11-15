# KN-Robot

Bot Discord independente da rede Nout, em Kotlin e Java 17+. Executa fora do Minecraft; não coloque este JAR na pasta de plugins. Inclui tickets privados, painéis configuráveis, categorias, formulários, equipe, históricos HTML e recuperação de operações interrompidas.

## Executar

1. Compile com `gradle test jar` nesta pasta. O executável será `build/libs/kn-robot-1.0.3.jar`.
2. Execute `java -jar build/libs/kn-robot-1.0.3.jar`. Na primeira execução será criado `config.properties`, sem conectar a serviços.
3. Configure o MySQL existente, `discord.guild-id` e a variável de ambiente `KN_ROBOT_TOKEN` (ou `discord.token`). Execute novamente. Um caminho alternativo pode ser passado após o nome do JAR.
4. Use uma aplicação Discord própria, com os escopos `bot` e `applications.commands`. Habilite Message Content Intent para salvar as conversas. Habilite também **Server Members Intent** para boas-vindas e cargo automático. Presence Intent não é necessário.
5. Siga [TICKETS.md](TICKETS.md) para criar painéis, categorias e o canal privado de registros.

Mantenha uma única instância do KN-Robot. O banco deve existir antes da inicialização; as tabelas de tickets serão criadas automaticamente. Erros de configuração ou conexão impedem a inicialização, sem apagar os dados existentes.

## Atividade e estado

Configure `minecraft.host` e `minecraft.port` apontando para o servidor Java ou proxy da rede. A consulta usa o protocolo de status do Minecraft, com tempo limite e limite de tamanho de resposta; não usa RCON. O servidor precisa responder às consultas de status (`enable-status=true`, quando aplicável). Para mostrar o total da rede, aponte para o proxy que informa esse total.

`activity.text` aceita `{online}` e `{max}`. A atualização ocorre a cada `activity.interval-seconds` (mínimo 15 segundos). Se o servidor não responder, a atividade muda para “Servidor indisponível”, com estado ausente, e tenta novamente automaticamente.

O comando `/robot`, visível e autorizado para quem tem Gerenciar servidor, responde de forma privada com jogadores online, latência do Discord, tempo de atividade e contagem de tickets por estado. As consultas usam uma fila limitada e não bloqueiam os eventos do Discord.

### Canal de status

Crie um canal de texto como `#status` e copie o ID do canal no modo desenvolvedor do Discord. No arquivo `config.properties` usado pelo bot, ajuste:

```properties
minecraft.host=jogar.mounthost.com.br
minecraft.port=25516
status.channel-id=ID_DO_CANAL
status.maintenance=
```

Dê ao bot acesso ao canal e as permissões de enviar mensagens, incorporar links e ler histórico. Reinicie o bot para publicar o painel. Ele atualiza a mesma mensagem no intervalo de `activity.interval-seconds` e guarda o ID ao lado do arquivo de configuração. Pode fixar a mensagem pelo Discord.

Preencha `status.maintenance` com o aviso de manutenção e reinicie o bot para exibir o aviso. Deixe em branco e reinicie para voltar ao estado detectado automaticamente.

## Migração do KN-Discord

Atualize o JAR do KN-Discord para remover a implementação antiga de tickets. Configure o KN-Robot com o **mesmo banco MySQL** usado anteriormente: ele preserva os nomes das tabelas `kn_dc_ticket_*`, históricos e registros de atendimentos. A opção de exigir vínculo consulta `kn_dc_links`, mantida pelo KN-Discord.

Use uma aplicação própria para o KN-Robot e publique os painéis novamente com `/ticketconfig publicar`: mensagens antigas pertencem ao bot anterior e os botões precisam ser substituídos. Os canais existentes continuam no banco; confira as permissões do novo bot nas categorias e canais já criados. Comandos de tickets registrados pela aplicação antiga podem ser removidos nas configurações de integrações do Discord depois da migração.

O KN-Discord mantém seu bot exclusivo de vinculação, cargos e recompensas. Não use o mesmo token simultaneamente nos dois projetos. O website continua lendo os históricos no mesmo banco; o KN-Robot não hospeda o website.

## Organização

- `RobotSettings.kt`: leitura e validação da configuração.
- `RobotContext.kt`: conexões MySQL e registros.
- `Main.kt`: ciclo de vida e encerramento dos serviços.
- `activity/`: consulta Minecraft e atividade do Discord.
- `commands/`: diagnóstico da rede.
- `tickets/`: comandos, atendimento, persistência, modelos, regras e geração de histórico em arquivos separados.

Os testes verificam persistência, limites, concorrência, permissões de atendimento, geração de históricos e consultas de status com um servidor local de teste. A conexão com Discord e MySQL reais deve ser validada após configurar as credenciais.

## Boas-vindas e cargo automático

Use `/welcome` e `/autorole` para configurar os recursos pelo Discord. Veja [WELCOME.md](WELCOME.md) para ativar Server Members Intent, escolher canal/cargo e personalizar a mensagem.

## Sorteios

Com a permissão **Gerenciar servidor**, use `/sorteio criar` e escolha o canal, o título, o prazo em minutos e de 1 a 4 vagas. Informe de 1 a 16 prêmios separados por `|`, com pelo menos um prêmio por vaga. Exemplo para quatro vagas:

```text
VIP | Chave | Moedas | Kit | Bônus
```

Os prêmios são distribuídos na ordem digitada e voltam à primeira vaga quando necessário. Nesse exemplo, o 1º recebe VIP e Bônus, e cada uma das outras vagas recebe um prêmio. Com uma vaga, todos os prêmios vão para a mesma pessoa. Cada vaga tem um vencedor distinto. Se faltarem inscritos, as vagas restantes ficam sem vencedor.

O botão **Participar** registra uma entrada por pessoa. **Sair** cancela a inscrição enquanto o sorteio estiver aberto. A opção `vinculado` exige vínculo com o Minecraft na inscrição e no sorteio, usando `kn_dc_links` no banco do bot. O banner Nout vem incluído e pode ser substituído pela opção `imagem` com uma URL HTTPS. Para publicar com o banner incluído, o bot precisa de **Anexar arquivos**, além de **Enviar mensagens** e **Inserir links**.

Ao vencer o prazo, o bot salva o resultado no MySQL e atualiza a mensagem. Use `/sorteio encerrar` para adiantar o resultado ou `/sorteio ressortear` para substituir uma vaga por um participante que ainda não ganhou. O ID fica no rodapé da embed. A equipe entrega os prêmios.
