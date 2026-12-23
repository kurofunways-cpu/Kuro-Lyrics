# Kuro Orbit 1.4

[**Baixar o APK para Android 8 ou superior**](https://github.com/kurofunways-cpu/Kuro-Lyrics/raw/refs/heads/kuro-orbit/orbit/Kuro-Orbit-1.4.apk) · [SHA-256](Kuro-Orbit-1.4.apk.sha256)

O Orbit instala um app independente do Kuro Lyrics. Toque na bolha para ver seus apps e arraste para mudar a posição. Toque no nome de um app para voltar a ele. Feche o painel com **×** ou toque fora dele.

**A versão 1.4 tem uma assinatura nova. Desinstale a versão anterior uma vez antes de instalar.** Depois, permita de novo a exibição sobre outros apps, o acesso ao uso e o Shizuku. A chave das versões 1.0 a 1.3 não estava disponível para esta atualização. O [APK 1.3](Kuro-Orbit.apk) continua aqui.

## Ficar sempre aberto

- Só você desliga a bolha: pela tela inicial do Orbit ou pela notificação. Uma falha passageira não a desativa mais.
- Se a permissão de exibição sumir por um momento, a bolha fica em pausa e volta quando a permissão voltar.
- Se um gerenciador do celular parar o Orbit sem o Android reiniciá-lo, uma verificação a cada 15 minutos traz a bolha de volta. Uma parada forçada nos ajustes do Android cancela essa verificação.
- Aceite **Ficar sempre aberto** para tirar o Orbit da economia de bateria. Alguns fabricantes têm uma lista própria de início automático que o Orbit não consegue alterar.
- **Último fechamento**, no fim da tela inicial, mostra a hora e o motivo registrados pelo Android 11 ou superior.

`tests/stay.py` reproduz essas situações no Android 15 emulado. Na 1.3, a bolha não voltava depois de uma parada pelo gerenciador nem depois de a permissão sumir e voltar. Falta confirmar em aparelhos reais.

## Começar

1. Instale o APK e abra **Kuro Orbit**. Toque em **Ativar bolha**.
2. Permita a exibição sobre outros apps e volte ao Orbit. Se o Android abrir uma lista, escolha **Kuro Orbit**. Libere **Acesso ao uso** para o histórico, o contador e os avisos. Mesmo com Shizuku, a medição de tempo depende desse acesso.
3. No Android 13 ou superior, permita a notificação para poder desativar a bolha por ela. Também é possível parar a bolha na tela inicial do Orbit.
4. Abra a bolha sobre outro aplicativo. Sem o Shizuku, a opção **Ajustes** abre as informações do app escolhido. Selecione **Forçar parada** e confirme no Android.

## Tempo de uso

Ao abrir um jogo ou outro app, você verá o tempo da sessão na bolha. Abra o painel para ver o app atual no topo, com o contador em segundos. **Última sessão** indica quanto tempo você usou cada app antes de sair dele. Trocar de app, apagar a tela ou bloquear o aparelho encerra a sessão. O tempo em segundo plano fica de fora.

O Orbit avisa a cada 20 minutos de uso contínuo, inclusive ao completar uma hora. Na tela inicial do Orbit, toque em **Tempo na bolha** ou **Avisos de tempo** para desligar cada opção separadamente. O contador do painel segue disponível. Para receber avisos, mantenha a bolha ativa.

O tempo é estimado pelos eventos de uso do Android. A troca de app pode levar alguns segundos para aparecer na bolha. Em tela dividida, o Orbit acompanha o último app que entrou em primeiro plano. Uma transição de até dois segundos entre telas do mesmo app mantém a sessão.

## Como ler o painel

**Na memória** mostra que o Android mantém um processo na RAM. Ele pode estar ocioso. O painel consulta o estado dos apps visíveis por meio do Shizuku.

- **Em cache** significa que o Android guardou o processo para facilitar a próxima abertura. Em geral, pode deixá-lo aí.
- **Serviço ativo** indica que o Android identificou um serviço do app. **Em segundo plano** indica outra atividade fora da tela. Nenhum desses estados mede o uso de bateria.
- **Em uso** mostra o tempo na tela. **Última sessão · 1 min** significa que o uso anterior durou um minuto. O Orbit mostra essa duração em uma linha separada.
- **Monitorado** indica que o Orbit acompanha o app após uma parada. A contagem mostra quantas tentativas automáticas já foram feitas.
- Se o Android não informar o estado, aparece **Estado indisponível**. Se a consulta ainda não alcançou o app, aparece só **Na memória**.

## Parar com um toque

Instale o [Shizuku](https://shizuku.rikka.app/download/) e siga o [guia de inicialização](https://shizuku.rikka.app/guide/setup/). No Android 11 ou superior é possível fazer o pareamento pela depuração sem fio, sem computador. Ao usar depuração, inicie o Shizuku de novo depois de reiniciar o celular. Em versões anteriores, use o método com computador indicado no guia.

No Orbit, toque em **Parada direta → Autorizar**. Com o Shizuku 13 ou superior ativo e autorizado, o botão **Parar** tenta encerrar o app selecionado imediatamente. Salve seu trabalho antes de tocar. Forçar a parada pode interromper música, downloads e notificações. Para revogar a autorização, use a lista de apps autorizados no Shizuku.

## Manter fechados

Com o **Shizuku** autorizado e o **Acesso ao uso** liberado, **Manter fechados** vem ativado. Toque em **Parar** ao lado do app desejado. O Orbit verifica se o processo sumiu e se o Android registrou a parada. Se o processo voltar, o Orbit confere duas vezes e consulta o estado atual. Só tenta parar automaticamente serviços e atividades de segundo plano reconhecidos. Um processo em cache continua monitorado sem gastar tentativas. Ainda é possível tocar em **Parar** manualmente. A detecção pode levar alguns segundos. Funciona com o painel fechado enquanto a bolha estiver ativa.

- A lista de monitoramento só inclui apps que você mandou parar no Orbit. Pode interromper notificações, música, alarmes e downloads desses apps.
- Abrir o app na tela encerra o monitoramento dele. O Orbit respeita uma nova abertura em primeiro plano mesmo quando ela veio de outro aplicativo.
- Toque em **Liberar** no painel para encerrar o monitoramento de todos, sem abrir os apps. Você também pode desativar **Manter fechados** na tela inicial.
- Cada toque em **Parar** permite até três novas tentativas por até 24 horas. O acompanhamento termina se a bolha parar ou as permissões forem perdidas. O Orbit mantém os nomes em memória apenas durante a execução. Não desativa pacotes nem altera a inicialização do sistema.
- Se o estado for desconhecido, o Orbit espera outra leitura. Se perder o acesso aos processos, encerra o monitoramento. Alguns fabricantes podem reiniciar serviços ou suspender o Orbit. A parada feita manualmente em **Ajustes** não inicia o monitoramento.

## O que aparece no painel

- **Na memória** mostra apps com ícone de inicialização no perfil atual cujo UID tem processo no Android. Inclui processos em cache. Um processo pode estar ocioso e o Android pode reiniciá-lo. Apps com UID compartilhado podem aparecer juntos. O Orbit recusa a parada direta se não consegue identificar um único app.
- **Recentes** mostra apps que foram para o primeiro plano nas últimas 24 horas, mesmo que já tenham sido fechados. A indicação **Parado · só no histórico** aparece quando o Android informa que o pacote está parado. É a alternativa quando não há acesso à lista de processos.
- O botão **Parar** também funciona para apps comuns pré-instalados com identificador próprio. Componentes essenciais, tela inicial, teclado e telefone padrão, administradores e serviços de acessibilidade ativos continuam com **Ajustes**. O painel indica o motivo. Se o Android não confirmar a parada, tente **Ajustes**. Orbit e Shizuku ficam fora da lista.
- A bolha usa um serviço em primeiro plano. O Android pode ocultar sobreposições em telas protegidas. O fabricante pode restringir o reinício em segundo plano. Desativar a bolha também desativa seu retorno automático até a próxima ativação.

## Dados e compilação

O painel atualiza a lista a cada cinco segundos. Para exibir o contador ou enviar avisos, o Orbit consulta mudanças de app a cada 2,5 segundos enquanto a bolha estiver ativa com a tela desbloqueada. Com apps monitorados, o serviço verifica os processos em intervalos de 2,5 a 8 segundos, sem acordar o aparelho. Para processos em cache ou sem atividade reconhecida, aguarda pelo menos 15 segundos entre consultas de estado. O processamento é local. O aplicativo não pede permissão de internet. Armazena preferências da bolha, sem gravar o histórico ou os nomes dos apps.

O código está na pasta `orbit` da branch `kuro-orbit`. Abra essa pasta no Android Studio ou use JDK 17, SDK 35 e Gradle 8.11.1. Na pasta, execute `gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` para gerar uma versão de desenvolvimento. O APK de desenvolvimento usa uma assinatura diferente.

A automação do GitHub executa testes e compilação e confere o hash, o alinhamento e a assinatura do APK distribuído. A assinatura de distribuição é própria do Orbit. Nenhuma chave privada está no repositório. A licença MIT da API Shizuku é incluída no APK.
