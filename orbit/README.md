# Kuro Orbit 1.1

[**Baixar o APK para Android 8 ou superior**](https://github.com/kurofunways-cpu/Kuro-Lyrics/raw/refs/heads/kuro-orbit/orbit/Kuro-Orbit.apk) · [SHA-256](Kuro-Orbit.apk.sha256)

O Orbit instala um app independente do Kuro Lyrics. Toque na bolha para ver seus apps e arraste para mudar a posição. Toque no nome de um app para voltar a ele. Feche o painel com **×** ou toque fora dele.

Se você já usa a versão 1.0, instale o APK por cima dela. A versão 1.1 usa a mesma assinatura.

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

## O que aparece no painel

- **Na memória** mostra apps com ícone de inicialização no perfil atual cujo UID tem processo no Android. Inclui processos em cache. Um processo pode estar ocioso e o Android pode reiniciá-lo. Apps com UID compartilhado podem aparecer juntos. O Orbit recusa a parada direta se não consegue identificar um único app.
- **Recentes** mostra apps que foram para o primeiro plano nas últimas 24 horas, mesmo que já tenham sido fechados. É a alternativa quando não há acesso à lista de processos.
- O botão **Parar** também funciona para apps comuns pré-instalados com identificador próprio. Componentes essenciais, tela inicial, teclado e telefone padrão, administradores e serviços de acessibilidade ativos continuam com **Ajustes**. O painel indica o motivo. Se o Android não confirmar a parada, tente **Ajustes**. Orbit e Shizuku ficam fora da lista.
- A bolha usa um serviço em primeiro plano. O Android pode ocultar sobreposições em telas protegidas. O fabricante pode restringir o reinício em segundo plano. Desativar a bolha também desativa seu retorno automático até a próxima ativação.

## Dados e compilação

O painel atualiza a lista a cada cinco segundos. Para exibir o contador ou enviar avisos, o Orbit consulta mudanças de app a cada 2,5 segundos enquanto a bolha estiver ativa com a tela desbloqueada. O processamento é local. O aplicativo não pede permissão de internet. Armazena preferências da bolha, sem gravar o histórico ou os nomes dos apps.

O código está na pasta `orbit` da branch `kuro-orbit`. Abra essa pasta no Android Studio ou use JDK 17, SDK 35 e Gradle 8.11.1. Na pasta, execute `gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` para gerar uma versão de desenvolvimento. O APK de desenvolvimento usa uma assinatura diferente.

A automação do GitHub executa testes e compilação e confere o hash, o alinhamento e a assinatura do APK distribuído. A assinatura de distribuição é própria do Orbit. Nenhuma chave privada está no repositório. A licença MIT da API Shizuku é incluída no APK.
