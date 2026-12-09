# Kuro Lyrics Android — 0.1

Primeira etapa da versão móvel. Android 6.0+ (API 23). Interface em português, seleção de pasta pelo sistema, busca recursiva de ZIPs, contador e atualização. A pasta é lembrada se o provedor conceder permissão persistente. Somente leitura; sem extração, IA, edição ou acesso ao YouTube. Sem permissão de internet no aplicativo.

## Instalar usando apenas o celular

1. Abra https://github.com/kurofunways-cpu/Kuro-Lyrics/actions?query=branch%3Aandroid e entre na conta GitHub.
2. Abra a execução bem-sucedida mais recente de **Android APK** na branch android.
3. Na seção Artifacts, baixe **Kuro-Lyrics-Android-0.1**. Extraia o ZIP e abra o APK.
4. Se necessário, autorize temporariamente a instalação de aplicativos dessa fonte. Escolha uma subpasta própria para os ZIPs, por exemplo Animes. Android 11+ pode bloquear a raiz de Downloads, do armazenamento e Android/data ou Android/obb.

O APK é de desenvolvimento (debug); uma compilação com outra chave poderá exigir desinstalar a versão anterior. Ainda não há distribuição de produção assinada.

## Compilação

JDK 17, Android SDK 36, Gradle 8.13 e AGP 8.13.2. GitHub Actions compila com gradle :app:assembleDebug e testa o scanner Java antes da compilação. Também é possível abrir no Android Studio usando Gradle 8.13 instalado. Não inclui Gradle Wrapper.

O funcionamento em aparelho real deve ser verificado. Esta branch é independente de main e recomeco; não instalar nem atualizar usando os arquivos BAT de Windows.
