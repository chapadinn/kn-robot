# Boas-vindas e cargo automático

No [Discord Developer Portal](https://discord.com/developers/applications), escolha o bot, abra **Bot → Privileged Gateway Intents** e habilite **Server Members Intent** antes de iniciar esta versão. Mantenha Message Content Intent habilitado para os históricos dos tickets. O bot recebe as entradas somente enquanto está ligado; não atribui cargos retroativamente.

Os comandos abaixo exigem **Gerenciar servidor**, com verificação em cada execução. Configurações são salvas na tabela `kn_robot_welcome` do MySQL e começam desativadas.

## Boas-vindas

```text
/welcome configurar canal:#boas-vindas mensagem:Olá {usuario}, bem-vindo(a) ao {servidor}! Somos {membros} membros. ativo:true
/welcome testar
/welcome status
/welcome configurar ativo:false
```

Variáveis: `{usuario}` menciona a pessoa, `{nome}` mostra seu nome de usuário, `{servidor}` mostra o nome do Discord e `{membros}` mostra a contagem informada pelo Discord naquele momento. Use `\n` para quebra de linha. A mensagem aceita até 1500 caracteres, com emojis e formatação do Discord; o resultado tem limite de 2000 caracteres. Apenas a pessoa que entrou pode ser notificada; menções gerais e de cargos ficam desativadas. `/welcome testar` é uma prévia privada e não publica no canal.

O bot precisa de **Ver canal** e **Enviar mensagens** no canal escolhido. Bots não recebem boas-vindas.

## Cargo automático

```text
/autorole configurar cargo:@Membro ativo:true
/autorole status
/autorole configurar ativo:false
```

Escolha um cargo comum. O bot precisa de **Gerenciar cargos**, e o cargo dele deve estar acima do cargo a atribuir. Cargos de integrações e `@everyone` não são aceitos. Se o Discord exigir 2FA para ações administrativas, a conta dona do bot precisa ter 2FA ativado.

O cargo é dado somente a novos membros humanos. Se houver triagem de regras, o bot espera a pessoa concluir essa etapa antes de atribuir o cargo. Alterar ou desativar a configuração não remove cargos já entregues. Falhas são registradas no log para conferência; não há repetição automática das atribuições recusadas.
