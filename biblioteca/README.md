# Kuro Limpeza para Android

[Baixar o script público](https://github.com/kurofunways-cpu/Kuro-Lyrics/raw/refs/heads/limpeza-biblioteca/biblioteca/Kuro-Limpeza.js) · [AutoJs6 para Android](https://github.com/SuperMonster003/AutoJs6/releases/latest)

Selecione e exclua um lote de arquivos na **Biblioteca → Tudo** do aplicativo oficial do ChatGPT em português. O script usa os controles de acessibilidade do Android. Funciona de forma independente do Kuro Lyrics e do Kuro Orbit.

## Como usar

1. Instale o AutoJs6 e ative o serviço dele em **Configurações → Acessibilidade**. Esse acesso permite ler e operar telas do aparelho. Use apenas scripts de confiança e desative o serviço após o uso se preferir.
2. Deixe **Biblioteca → Tudo** aberta no começo da lista, na conta desejada. Importe o arquivo `Kuro-Limpeza.js` no AutoJs6 e toque em **▶**.
3. Na versão pública, cole os nomes completos separados por `|` ou por linhas. Uma cópia com a lista preenchida pula essa etapa. Nomes podem se repetir na Biblioteca. Use **Só selecionar** se houver dúvida.
4. Escolha **Apagar … sem pastas** para enviar o lote à lixeira. O script tenta trazer o ChatGPT para a frente. Se necessário, volte à Biblioteca em até 45 segundos. Deixe a tela parada durante a seleção.

**A opção Apagar pode concluir a exclusão imediatamente.** O script só inclui uma pasta quando ela foi configurada, a opção com o nome da pasta foi escolhida e o número de itens coincide. A exclusão da pasta pode afetar todo o conteúdo dela. O script não abre a pasta para conferir os arquivos internos.

## Como funciona

- Procura títulos inteiros em até sete telas, começando na posição atual. Usa a contagem exibida pelo ChatGPT a cada ação. A identificação é pelo nome visível, sem acesso ao ID do arquivo. Um homônimo fora da tela pode passar despercebido.
- Pode limpar a seleção anterior. Se faltar algum nome, houver dois iguais visíveis ou mudar a janela durante a seleção, ele para antes da lixeira. O **X** sai do modo de seleção.
- Tenta acionar a lixeira uma vez. Só confirma um diálogo de exclusão que reconheça. Se a versão do app não expuser os rótulos esperados, confira o que ficou marcado ou a mensagem do ChatGPT antes de concluir manualmente.
- Não usa senha, token, captura de tela ou requisições próprias de rede. A ação de excluir é feita pelo ChatGPT. O script termina após um lote e não verifica o resultado no servidor.

## Lista local opcional

Para reutilizar os mesmos nomes, edite apenas a variável `batch` na sua cópia local. Deixe `folder` como `null` para omitir a opção de pasta. Não publique a lista pessoal.

```js
var batch = {
    files: ["Anotações", "Rascunho"],
    folder: { name: "Exemplos", size: 3 }
};
```

## Verificação

Execute `node --test biblioteca/test/limpeza.test.js` na raiz da branch. Os testes usam uma simulação da interface de acessibilidade. A compatibilidade com o aplicativo em um dispositivo físico ainda não foi verificada.
