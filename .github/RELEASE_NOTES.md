## Baixar

**[bloqueio.apk](https://github.com/Heatxfps/bloqueio/releases/latest/download/bloqueio.apk)**: Android 10 ou mais novo.

> ⚠️ Instalar o APK **não** basta. O Bloqueio só consegue travar a VPN, impedir a desinstalação e suspender apps depois de virar **Device Owner** pelo computador. Para isso, siga o **[passo a passo de instalação](https://github.com/Heatxfps/bloqueio/blob/main/docs/INSTALACAO.md)** (uns 15 minutos).

## O que mudou na 1.0.6

- **Senha certa recusada depois de um erro.** O campo guardava, escondido, o que tinha sido digitado antes, e a nova tentativa se juntava a ele. Agora ele esvazia a cada tentativa e ao sair do app.
- **Registro da senha.** A tela do Admin mostra, sem precisar entrar, quando a senha foi trocada, por qual meio, e quantas tentativas erradas houve. O registro continua ao atualizar o app.
- **Ver a senha.** Um botão de olho mostra o que foi digitado.
- **Confirmação ao trocar.** Trocar ou redefinir a senha agora pede a nova duas vezes, para um erro de digitação não virar a senha.

### Na 1.0.5

- **O Tailscale não desliga mais quando o seu servidor de DNS cai.** Só o DNS muda, para o da Cloudflare que bloqueia malware e pornografia, e volta sozinho quando o servidor responde.
- **Teste da volta sem afetar a internet.** Preencha o **IP do servidor** (100.x.y.z) em **Admin › VPN Tailscale**. Sem ele, a volta só é testada com a tela apagada. **Último teste** mostra o motivo do estado atual.
- **DNS travado.** Com a trava da VPN ligada, não dá para trocar o DNS privado do Android nem desligar o DNS do Tailscale. Um DNS privado que já estivesse configurado é retirado.
- **Atenção:** se o seu servidor também é o *exit node*, a internet para enquanto ele estiver fora, porque a VPN não é mais desligada. Com o servidor fora, redes que bloqueiam a porta 853 também ficam sem internet. Exige Tailscale 1.78 ou mais novo.

### Na 1.0.4

- **Apps confundidos com jogo.** Alguns apps vêm marcados como jogo sem ser (ex.: nível de bolha). Em **Regras › Jogos**, o admin toca em **Não é jogo** e o app sai da cota. Para voltar a contar, não precisa de senha.
- **VPN sem queda enquanto você usa o celular.** O teste de volta do servidor ficou curto (para no primeiro sucesso) e, por padrão, só roda com a tela apagada (**Admin › VPN › Testar só com a tela apagada**).
- **Atalho da pasta segura.** Um ícone **Pasta segura** próprio na gaveta de apps abre só a pasta. Arraste para a tela inicial.
- **Religar opções sozinho.** Ao desligar uma opção no Admin, escolha quando ela volta: em 15 min, em 1 h, num horário escolhido ou só à mão.

### Na 1.0.3

- **Ligar e desligar cada cota.** Em **Admin › Cotas diárias**, redes sociais e jogos têm um interruptor próprio. Com a cota desligada, a categoria não conta tempo nem é bloqueada por cota, e a Home e a notificação mostram "Sem limite". Foco e descanso continuam valendo.

### Na 1.0.2

- **Cota de redes contando no ritmo certo.** Ao acordar o celular, o contador "recuperava" o tempo de tela apagada e cobrava na cota se você abrisse o Reels logo em seguida. Agora só conta o tempo em que o Reels ou o Shorts estão de fato na tela.
- **Reels bloqueado também depois da gaveta.** Com a cota esgotada, abrir e fechar a gaveta de notificações deixava rolar o Reels à vontade. Agora o app confere a tela a cada segundo e tira você de lá.
- *(1.0.1)* No Samsung, o app liga sozinho *Notif. ao vivo para todos apps*, que libera a Now Bar.

Quem já tem uma versão anterior só precisa instalar por cima: `adb install -r bloqueio.apk`, ou abrir o arquivo no celular.

## O que o app faz

- **Cotas diárias** de redes sociais e de jogos, contadas segundo a segundo. Nas redes, só **Reels e Shorts** descontam e, quando a cota acaba, só eles são bloqueados.
- **Modos de foco**: Parcial, Total e Bloquear, com cronômetro na **Now Bar** (One UI 8+).
- **Horário de descanso**, com um Hub que só deixa abertos os apps essenciais.
- **Pasta segura** com ambiente limpo, para os apps de banco.
- **VPN travada no Tailscale**, com DNS de reserva filtrado quando o seu servidor de DNS cai (opcional).
- **Proteção contra desinstalação** e um **Admin** com senha mestra e código de recuperação.

O APK é assinado sempre com a mesma chave, então as próximas versões instalam por cima desta.
