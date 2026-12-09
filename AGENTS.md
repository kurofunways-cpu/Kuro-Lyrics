# Kuro Lyrics Android — 0.1

Branch android exclusivamente para Android. Preservar main e recomeco (Windows). Projeto Java nativo sem dependências de terceiros no aplicativo, minSdk 23, compileSdk/targetSdk 36, AGP 8.13.2, Gradle 8.13, JDK 17.

Escopo: localizar ZIPs na pasta selecionada via Storage Access Framework; busca recursiva somente leitura, contador, lista e persistência de acesso quando concedida. Não extrair, enviar ou modificar mídia, nem acessar YouTube. A etapa seguinte só deve ser implementada quando solicitada.

GitHub Actions: Android APK executa os testes Java e compila APK debug; guardar artefato ZIP contendo APK. Não incluir credenciais/chaves privadas no GitHub. Debug não oferece garantia de assinatura idêntica entre builds; planejar assinatura persistente antes de distribuição estável.

Verificar o resultado real da execução antes de declarar compilação aprovada; teste em aparelho Android pendente. Não inventar resultados de testes.
