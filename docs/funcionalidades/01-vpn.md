# 01 · VPN travada no Tailscale + DNS de reserva

## Objetivo
Ninguém consegue trocar ou desligar a VPN, e o único app permitido é o Tailscale. O servidor da pessoa é o **DNS** dos aparelhos no Tailscale. Se ele cair (ex.: falta de energia), a internet continua, o Tailscale **não é desligado** e o conteúdo segue filtrado, pelo DNS da Cloudflare que bloqueia malware e pornografia.

> O servidor é só o DNS, não o *exit node*. Com um exit node fora do ar, trocar o DNS não devolve a internet.

## Como funciona
1. **Trava** (Device Owner):
   - Política `ForceEnabled = true` do Tailscale (`setApplicationRestrictions`): o botão **Desconectar** fica desabilitado.
   - `setAlwaysOnVpnPackage(admin, "com.tailscale.ipn", lockdown = false)`: o sistema religa o Tailscale sozinho. **Sem lockdown** de propósito: com ele o DNS do aparelho inteiro parou de funcionar (testado no S25 Ultra / Android 17).
   - `DISALLOW_CONFIG_VPN` (não dá para trocar de VPN) e `DISALLOW_CONFIG_PRIVATE_DNS` (um DNS privado escolhido à mão passaria por cima do DNS do servidor). Um DNS privado que já estivesse fixado é retirado.
2. **Queda** (`HostMonitor`, a cada 5 s com a tela ligada, 30 s apagada, e quando a tela acende):
   - Pergunta ao DNS da VPN, sem cache. Falhou com a rede física ok → repete 1 s depois (cada pergunta espera até 2,5 s); na 3ª falha, troca: uns 10 a 15 s com a tela ligada. Se o Tailscale ainda não conectou, espera cerca de 30 s antes de trocar.
   - **Primeiro** o DNS privado do Android é fixado em `family.cloudflare-dns.com`; **depois** a política `UseTailscaleDNSSettings = never` faz o Tailscale largar o DNS do servidor.
3. **Volta**: a cada verificação o app manda uma pergunta DNS **direto para o IP do servidor** pela VPN (`DnsProbe`). A internet segue na Cloudflare o tempo todo, então o teste não derruba nada, nem com a tela ligada.
   - Após 3 respostas seguidas, com 2 s entre elas (uns 5 a 12 s com a tela ligada): **primeiro** o Tailscale retoma o DNS do servidor (`UseTailscaleDNSSettings = always`; apagar a política não basta, porque o Tailscale guarda o último valor); **depois** o filtro sai. Se o servidor não atender logo em seguida, o filtro volta e nova tentativa só ocorre após 30 s.
   - **Sem o IP preenchido** não há como perguntar direto: o app troca de volta e confere, a cada 5 min e só com a tela apagada.

## Sem brecha
- Nas duas trocas os dois DNS se sobrepõem: em nenhum momento vale o DNS da operadora ou do Wi‑Fi.
- O filtro nunca é solto durante a queda. Preço: numa rede que bloqueia DNS criptografado (porta 853), com o servidor fora, não há internet.
- Se o Android recusar o filtro, o DNS do servidor é mantido: sem internet, mas sem brecha. O filtro é gravado com `WRITE_SECURE_SETTINGS`, porque a API do Device Owner testa a conexão antes de aceitar, e com o servidor fora não há DNS para esse teste.

Os eventos ficam no logcat com a tag `HostMonitor` (`adb logcat -s HostMonitor`).

## Estados (mostrados na Home e na Now Bar)
`Protegida` (verde) · `Ligada — DNS de reserva` (laranja) · `Conectando` (azul) · `Sem internet` · `Sem proteção do sistema` (cinza)

## Ajustes (somente admin)
Liga/desliga a trava e o **IP do servidor** no Tailscale (100.x.y.z). **Último teste** mostra o motivo do estado atual.
