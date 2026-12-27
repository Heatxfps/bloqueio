# 01 · VPN travada no Tailscale + failover

## Objetivo
Ninguém consegue trocar ou desligar a VPN, e o único app permitido é o Tailscale. Se o servidor (exit node) cair, o celular não fica sem internet: primeiro troca só o DNS pelo da Cloudflare com filtro (malware e pornografia) e mantém a VPN; se não bastar, desliga a VPN e mantém o filtro. **Nada para configurar** no app.

## Como funciona
1. **Trava** (Device Owner):
   - Política gerenciada do Tailscale `ForceEnabled = true` via `setApplicationRestrictions` → o botão **Desconectar** do Tailscale fica desabilitado.
   - `setAlwaysOnVpnPackage(admin, "com.tailscale.ipn", lockdown = false)`: o sistema religa o Tailscale sozinho. **Sem lockdown** de propósito: com lockdown o DNS do aparelho inteiro parou de funcionar junto com o Tailscale (testado no S25 Ultra / Android 17), e ele cortaria a internet justamente no failover.
   - Restrição `DISALLOW_CONFIG_VPN` (não dá para adicionar/trocar VPN em Configurações).
2. **Detecção de queda sem configuração** (`HostMonitor`, a cada 30 s no `GuardService`):
   - O Android valida a rede física (Wi‑Fi/dados) por fora da VPN (`NET_CAPABILITY_VALIDATED`).
   - Se a rede física **está validada** mas `https://connectivitycheck.gstatic.com/generate_204` **não responde pela VPN**, quem caiu foi o servidor.
   - Sem rede física validada (sem sinal) → estado `Sem internet`, nada é desconectado.
   - Cada verificação faz 2 tentativas em 2 destinos (gstatic e Cloudflare), para um soluço da rede não contar.
   - 4 verificações seguidas falhando (~2 min) → **DNS de reserva** (`backupDns`, padrão ligado): a política `UseTailscaleDNSSettings = never` faz o Tailscale parar de usar o DNS do servidor, e o DNS privado do Android é fixado em `family.cloudflare-dns.com`, com `DISALLOW_CONFIG_PRIVATE_DNS`. A VPN **continua ligada**.
   - Sem internet mesmo com o outro DNS (o servidor também é o exit node) → **failover**, com o filtro da Cloudflare ainda ligado: `ForceEnabled = false` e o always-on é removido, o que derruba a VPN.
3. **Retorno**: a cada `retryMinutes` (padrão 5) o always-on é reposto e a internet é testada **pela rede da VPN**, a cada ~1 s, até dar certo. Funcionou → `ForceEnabled` de volta; não respondeu em 10 s (tela ligada) ou 20 s (tela apagada) → remove o always-on de novo.
   - **Não existe teste sem queda.** O Tailscale manda todo o tráfego para o servidor (exit node), então, enquanto ele está ligado com o servidor fora, não passa internet. O teste curto reduz a queda de ~45 s para poucos segundos.
   - **Só com a tela apagada** (`probeOnlyScreenOff`, padrão ligado): com a tela ligada o teste não roda, e a tela apagando dispara um teste na hora (respeitando o intervalo). Assim a queda nunca acontece enquanto o celular está em uso. O preço: se você usar o celular sem parar, a VPN só volta quando a tela apagar.
   - No DNS de reserva o teste devolve o DNS do servidor e faz uma consulta **sem cache**; respondeu → volta ao normal, com o DNS privado que a pessoa usava antes.
   - Rede que bloqueia DNS criptografado (porta 853): o filtro é solto para não cortar a internet e tentado de novo a cada `retryMinutes`.
4. **Auto-cura**: fora do failover o always-on é reaplicado a cada verificação, e o sistema religa o Tailscale sozinho.

> **Por que não usar os intents `CONNECT_VPN`/`DISCONNECT_VPN` do Tailscale?** Remover o always-on revoga a permissão de VPN do Tailscale, e a janela do Android para concedê-la de novo é bloqueada pela restrição `DISALLOW_CONFIG_VPN` (o Tailscale mostra erro ao tentar ligar). Repor o always-on pelo Device Owner concede a permissão sem janela.

Os eventos ficam no logcat com a tag `HostMonitor` (`adb logcat -s HostMonitor`).

## Estados (mostrados na Home e na Now Bar)
`Protegida` (verde) · `Sem internet` · `Ligada — DNS de reserva` (laranja) · `Servidor fora — sem VPN` (laranja) · `Testando retorno` (azul) · `Sem Device Owner` (cinza)

## Ajustes (somente admin)
Liga/desliga a trava e o **DNS da Cloudflare na queda**, o intervalo de teste de retorno e **Testar só com a tela apagada**.
