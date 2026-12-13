# Kuro Orbit 1.2

[**Baixar o APK para Android 8 ou superior**](https://github.com/kurofunways-cpu/Kuro-Lyrics/raw/refs/heads/kuro-orbit/orbit/Kuro-Orbit.apk) · [SHA-256](Kuro-Orbit.apk.sha256)

O Orbit instala um app independente do Kuro Lyrics. Toque na bolha para ver seus apps e arraste para mudar a posição. Toque no nome de um app para voltar a ele. Feche o painel com **×** ou toque fora dele.

Instale a atualização sobre a versão 1.0 ou 1.1. A versão 1.2 usa a mesma assinatura.

## Começar

1. Instale o APK e abra **Kuro Orbit**. Toque em **Ativar bolha**.
2. Permita a exibição sobre outros apps e volte ao Orbit. Se o Android abrir uma lista, escolha **Kuro Orbit**. Libere **Acesso ao uso** para o histórico, o contador e os avisos. Mesmo com Shizuku, a medição de tempo depende desse acesso.
3. No Android 13 ou superior, permita a notificação para poder desativar a bolha por ela. Também é possível parar a bolha na tela inicial do Orbit.
4. Abra a bolha sobre outro aplicativo. Sem o Shizuku, a opção **Ajustes** abre as informações do app escolhido. Selecione **Forçar parada** e confirme no Android.

## Tempo de uso

Ao abrir um jogo ou outro app, você verá o tempo da sessão na bolha. Abra o painel para ver o app atual no topo, com o contador em segundos. **Última sessão** indica quanto tempo você usou cada app antes de sair dele. Trocar de app, apagar a tela ou bloquear o aparelho encerra a sessão. O tempo em segundo plano fica de fora.

O Orbit avisa a cada 20 minutos de uso contínuo, inclusive ao completar uma hora. Na tela inicial do Orbit, toque em **Tempo na bolha** ou **Avisos de tempo** para desligar cada opção separadamente. O contador do painel segue disponível. Para receber avisos, mantenha a bolha ativa.

O tempo é estimado pelos eventos de uso do Android. A troca de app pode levar alguns segundos para aparecer na bolha. Em tela dividida, o Orbit acompanha o último app que entrou em primeiro plano. Uma transição de até dois segundos entre telas do mesmo app mantém a sessão.

## Parar com um toque

Instale o [Shizuku](https://shizuku.rikka.app/download/) e siga o [guia de inicialização](https://shizuku.rikka.app/guide/setup/). No Android 11 ou superior é possível fazer o pareamento pela depuração sem fio, sem computador. Ao usar depuração, inicie o Shizuku de novo depois de reiniciar o celular. Em versões anteriores, use o método com computador indicado no guia.

No Orbit, toque em **Parada direta → Autorizar**. Com o Shizuku 13 ou superior ativo e autorizado, o botão **Parar** tenta encerrar o app selecionado imediatamente. Salve seu trabalho antes de tocar. Forçar a parada pode interromper música, downloads e notificações. Para revogar a autorização, use a lista de apps autorizados no Shizuku.

## Manter fechados

Com o **Shizuku** autorizado e o **Acesso ao uso** liberado, **Manter fechados** vem ativado. Toque em **Parar** ao lado do app desejado. O Orbit verifica se o processo sumiu e se o Android registrou a parada. Se o processo voltar em segundo plano, o Orbit confere duas vezes, consulta o estado atual do app e tenta pará-lo de novo. A detecção pode levar alguns segundos. Funciona com o painel fechado enquanto a bolha estiver ativa.

- A lista de monitoramento só inclui apps que você mandou parar no Orbit. Pode interromper notificações, música, alarmes e downloads desses apps.
- Abrir o app na tela encerra o monitoramento dele. O Orbit respeita uma nova abertura em primeiro plano mesmo quando ela veio de outro aplicativo.
- Toque em **Liberar** no painel para encerrar o monitoramento de todos, sem abrir os apps. Você também pode desativar **Manter fechados** na tela inicial.
- Cada toque em **Parar** permite até três novas tentativas por até 24 horas. O acompanhamento termina se a bolha parar ou as permissões forem perdidas. O Orbit mantém os nomes em memória apenas durante a execução. Não desativa pacotes nem altera a inicialização do sistema.
- Se o Android não permitir verificar o processo ou não reconhecer o estado, a parada automática é interrompida. Alguns fabricantes podem reiniciar serviços ou suspender o Orbit. A parada feita manualmente em **Ajustes** não inicia o monitoramento.

## O que aparece no painel

- **Na memória** mostra apps com ícone de inicialização no perfil atual cujo UID tem processo no Android. Inclui processos em cache. Um processo pode estar ocioso e o Android pode reiniciá-lo. Apps com UID compartilhado podem aparecer juntos. O Orbit recusa a parada direta se não consegue identificar um único app.
- **Recentes** mostra apps que foram para o primeiro plano nas últimas 24 horas, mesmo que já tenham sido fechados. A indicação **Parado · só no histórico** aparece quando o Android informa que o pacote está parado. É a alternativa quando não há acesso à lista de processos.
- O botão **Parar** também funciona para apps comuns pré-instalados com identificador próprio. Componentes essenciais, tela inicial, teclado e telefone padrão, administradores e serviços de acessibilidade ativos continuam com **Ajustes**. O painel indica o motivo. Se o Android não confirmar a parada, tente **Ajustes**. Orbit e Shizuku ficam fora da lista.
- A bolha usa um serviço em primeiro plano. O Android pode ocultar sobreposições em telas protegidas. O fabricante pode restringir o reinício em segundo plano. Desativar a bolha também desativa seu retorno automático até a próxima ativação.

## Dados e compilação

O painel atualiza a lista a cada cinco segundos. Para exibir o contador ou enviar avisos, o Orbit consulta mudanças de app a cada 2,5 segundos enquanto a bolha estiver ativa com a tela desbloqueada. Com apps monitorados, o serviço também verifica os processos em intervalos de 2,5 a 8 segundos, sem acordar o aparelho. O processamento é local. O aplicativo pede internet apenas para consultar e baixar atualizações quando o usuário toca em Atualizar app. Armazena preferências da bolha, sem gravar o histórico ou os nomes dos apps.

O código está na pasta `orbit` da branch `kuro-orbit`. Abra essa pasta no Android Studio ou use JDK 17, SDK 35 e Gradle 8.11.1. Na pasta, execute `gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` para gerar uma versão de desenvolvimento. O APK de desenvolvimento usa uma assinatura diferente.

A automação do GitHub executa testes e compilação e confere o hash, o alinhamento e a assinatura do APK distribuído. A assinatura de distribuição é própria do Orbit. Nenhuma chave privada está no repositório. A licença MIT da API Shizuku é incluída no APK.

## Áudio por aplicativo (experimental, código-fonte)

Ative a bolha, autorize o Shizuku, conecte o dispositivo e abra **Áudio por aplicativo**. Toque na saída ao lado de um app e escolha **Áudio do celular**, outro dispositivo identificado ou **Saída atual**. A troca é solicitada imediatamente, sem botão de aplicar. Se a TV estiver apenas na rota de mídia, deixe o YouTube na saída atual e selecione o alto-falante para o jogo. O nome da TV não significa que ela é um destino AudioPolicy selecionável. O serviço Shizuku tenta registrar uma política de reprodução AudioPolicy com regras de UID e saída física/IP; não captura áudio nem altera foco. Android 11+; APIs internas podem ser bloqueadas pela ROM e a permissão MODIFY_AUDIO_ROUTING é privilegiada. O UID deve pertencer exclusivamente ao app no perfil atual.

O Android aceitar a política não confirma que o áudio chegou ao destino: teste com YouTube e jogo simultâneos. SmartCast pode usar um remote submix virtual incompatível com ROUTE_FLAG_RENDER; nesse caso use o Cast nativo do YouTube se disponível. Não selecione um dispositivo que não corresponda ao destino. A tela lista somente saídas elegíveis para a tentativa; o diagnóstico fica em uma opção avançada. Use **Restaurar todos os apps** para remover a política, ou desative a bolha (o processo Shizuku não é daemon). Quando uma saída é desconectada, o serviço tenta remover a política. Se a limpeza falhar, desative a bolha. Não há aplicação automática após reiniciar nem garantias para Bluetooth LE ou espelhamento de tela. O foco de áudio continua sob controle dos apps/Android.

O APK assinado da versão 1.2 permanece inalterado. A compilação de desenvolvimento usa assinatura diferente. Referência AOSP: https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android11-release/media/java/android/media/AudioManager.java .


## Atualizar pelo aplicativo (1.5+)

Na tela inicial, toque em **Atualizar app**. O Orbit consulta exclusivamente a release orbit-latest, baixa o APK versionado por HTTPS, verifica SHA-256, pacote, versão e assinatura igual à instalada e abre o instalador do Android. A instalação requer confirmação e, na primeira vez, autorização de fontes desconhecidas. Não instala em silêncio.

A publicação ocorre somente após os testes do workflow e exige a chave de distribuição original (ou uma nova chave para migração única). Configure em Settings > Secrets and variables > Actions: ORBIT_KEYSTORE_B64 (arquivo de keystore em base64), ORBIT_STORE_PASSWORD, ORBIT_KEY_ALIAS e ORBIT_KEY_PASSWORD. Nunca publique a chave no Git. APKs debug de runners diferentes não são uma cadeia de atualização confiável. Sem esses secrets, o workflow não publica release assinada e o botão informa que não há versão publicada. A versão debug continua disponível como artefato para testes.

### Diagnóstico de SmartCast (1.6)

No RedMagic NX769J com Android 16, a Toshiba foi informada como rota de mídia/vídeo, mas não apareceu como dispositivo de saída independente. O teste real relatado pelo usuário manteve o áudio na TV. A versão 1.6 explicita o papel de reprodução na política e acrescenta **Verificar saída do áudio**, que consulta apenas os UIDs selecionados via Shizuku, sem gravar áudio. A interface marca as escolhas como pedidos, não como sucesso. A verificação pode não ter dados ou não refletir redirecionamentos do fabricante. Reinicie a reprodução depois de escolher a saída; se ainda falhar, encerre o espelhamento e use o Cast próprio do YouTube, se compatível. Não há confirmação de que o SmartCast permita separar áudio por app.
