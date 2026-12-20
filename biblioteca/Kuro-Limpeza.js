// Kuro Limpeza 1.0 • AutoJs6 (Android) • Biblioteca do ChatGPT em português.
// O lote fica neste aparelho. A versão pública pede os nomes se a lista estiver vazia.
(function () {
    "use strict";
    var batch = { files: [], folder: null };
    var PKG = "com.openai.chatgpt";
    var CLICK = 16, LONG_CLICK = 32, FORWARD = 4096;
    var labelsDelete = /^(?:excluir|apagar|deletar|delete|mover para (?:a )?lixeira)(?: (?:os |as )?(?:itens|arquivos|imagens|files|items)(?: selecionad[oa]s| selected)?)?$/i;
    var titleCount = /^(\d+) (?:(?:item|itens|arquivos?|imagem|imagens) )?selecionad[oa]s?$/i;
    var selectedWindow, requested = false;

    function stop(why) { throw new Error(why); }
    function clean(s) { return s == null ? "" : String(s).trim(); }
    function labelsOf(raw) {
        return unique([clean(raw.getText()), clean(raw.getContentDescription())]
            .join("\n").split(/[\r\n]+/).map(clean).filter(Boolean));
    }
    function has(n, pattern) { return n.labels.some(function (s) { return pattern.test(s); }); }
    function unique(values) { return values.filter(function (v, i) { return values.indexOf(v) === i; }); }
    function nodes(s, pattern) { return s.nodes.filter(function (n) { return has(n, pattern); }); }
    function mid(n) { return (n.y + n.bottom) / 2; }
    function belongs(n, p) {
        while (n && n !== p) n = n.parent;
        return !!n;
    }
    function near(a, b) {
        return a.y < mid(b) && a.bottom > mid(b) || b.y < mid(a) && b.bottom > mid(a);
    }
    function target(n, action, maxHeight) {
        while (n && n.bottom - n.y <= maxHeight) {
            if (n.visible && n.enabled && (action === LONG_CLICK ? n.longClick : n.click)) return n;
            n = n.parent;
        }
        return null;
    }
    function oneButton(list, h) {
        var buttons = unique(list.map(function (n) { return target(n, CLICK, h); }).filter(Boolean));
        return buttons.length === 1 ? buttons[0] : null;
    }
    function rootNow() {
        var root = auto.service.getRootInActiveWindow();
        return root && String(root.getPackageName()) === PKG ? root : null;
    }

    // Só usa nós visíveis do aplicativo oficial. Retângulos associam rótulos a
    // controles. Não há toque por coordenada, nem captura de imagem da tela.
    function snapshot() {
        var root = rootNow();
        if (!root) return null;
        var s = { nodes: [], window: Number(root.getWindowId()) }, seen = 0;
        function visit(raw, parent, depth) {
            if (!raw || String(raw.getPackageName()) !== PKG) return;
            if (++seen > 1100 || depth > 65) stop("Tela complexa demais para conferir.");
            var b = new android.graphics.Rect();
            raw.getBoundsInScreen(b);
            var n = {
                raw: raw, parent: parent, x: b.left, y: b.top, right: b.right, bottom: b.bottom,
                visible: !!raw.isVisibleToUser() && b.right > b.left && b.bottom > b.top,
                enabled: !!raw.isEnabled(), click: !!raw.isClickable(), longClick: !!raw.isLongClickable(),
                mark: !!raw.isChecked() || !!raw.isSelected(), check: !!raw.isCheckable(),
                scroll: !!raw.isScrollable(), labels: []
            };
            if (!parent) {
                s.h = b.bottom - b.top;
                s.top = b.top;
                s.w = b.right - b.left;
            }
            if (n.visible && !raw.isPassword()) {
                n.labels = labelsOf(raw);
                s.nodes.push(n);
            }
            for (var k = 0, len = raw.getChildCount(); k < len; k++) visit(raw.getChild(k), n, depth + 1);
        }
        visit(root, null, 0);
        return s;
    }

    function verify(n, root) {
        if (!root || !n || root.getWindowId() !== n.raw.getWindowId() || !n.raw.refresh() ||
            !n.raw.isVisibleToUser() || n.raw.isPassword() || String(n.raw.getPackageName()) !== PKG ||
            labelsOf(n.raw).join("\n") !== n.labels.join("\n") ||
            (!!n.raw.isChecked() || !!n.raw.isSelected()) !== n.mark) {
            stop("A tela mudou. Operação interrompida.");
        }
        var b = new android.graphics.Rect();
        n.raw.getBoundsInScreen(b);
        if (b.left !== n.x || b.top !== n.y || b.right !== n.right || b.bottom !== n.bottom) {
            stop("A posição do controle mudou.");
        }
    }
    function perform(n, action, row) {
        var root = rootNow();
        if (row) {
            if (row.title !== n) verify(row.title, root);
            if (row.row !== n && row.row !== row.title && row.row.visible) verify(row.row, root);
        }
        verify(n, root);
        if (!n.raw.isEnabled() || !n.raw.performAction(action)) stop("Controle indisponível. Confira a tela.");
    }

    function library(s) {
        if (!s || !s.h || !s.w) return null;
        function tab(re) {
            var a = nodes(s, re).filter(function (n) { return mid(n) < s.top + 0.4 * s.h; });
            return a.length === 1 ? a[0] : null;
        }
        var all = tab(/^Tudo$/i), pictures = tab(/^Imagens$/i), files = tab(/^Arquivos$/i);
        if (!all || !pictures || !files || !near(all, pictures) || !near(all, files) ||
            !(all.x < pictures.x && pictures.x < files.x) || pictures.mark || files.mark) return null;
        s.line = Math.max(all.bottom, pictures.bottom, files.bottom);
        var head = s.nodes.filter(function (n) { return mid(n) < all.y; });
        var numbers = [];
        head.forEach(function (n) {
            n.labels.forEach(function (v) {
                var m = titleCount.exec(v);
                if (m) numbers.push(+m[1]);
            });
        });
        if (unique(numbers).length > 1) return null;
        s.selecting = numbers.length > 0;
        s.count = s.selecting ? numbers[0] : 0;
        if (!s.selecting && !head.some(function (n) { return has(n, /^(?:Minha )?Biblioteca(?: de arquivos)?$/i); })) return null;
        s.head = head;
        return s;
    }

    function getPage(expected) {
        var s = library(snapshot());
        if (!s || s.window !== selectedWindow) stop("Saí da Biblioteca. A seleção não foi enviada.");
        if (s.count !== expected) stop("A contagem mudou. Confira a seleção antes de continuar.");
        return s;
    }
    function waitCount(wanted, old) {
        for (var a = 0; a < 20; a++) {
            sleep(150);
            var p = snapshot();
            if (!p || p.window !== selectedWindow) stop("Janela alterada durante a seleção.");
            var s = library(p);
            if (s && s.count === wanted) return s;
            if (s && s.count !== old) stop("Contagem inesperada. Confira os itens marcados.");
        }
        stop("O ChatGPT não confirmou a seleção.");
    }
    function openLibrary() {
        toast("Abra Biblioteca → Tudo no ChatGPT e deixe a lista no início.");
        if (!rootNow()) app.launchPackage(PKG);
        for (var i = 0; i < 100; i++) {
            sleep(450);
            var s = library(snapshot());
            if (s) {
                selectedWindow = s.window;
                sleep(400);
                return getPage(s.count);
            }
        }
        stop("Não encontrei Biblioteca → Tudo. Abra a lista e tente de novo.");
    }

    // Procura o título inteiro, inclusive quando o Compose junta o título e a
    // data no mesmo nó. Nunca usa uma parte do nome ou uma posição na lista.
    function rowFor(s, item) {
        var titles = s.nodes.filter(function (n) {
            return mid(n) > s.line && n.bottom - n.y < s.h / 5 && n.labels.some(function (v) {
                if (v === item.name) return true;
                var meta = item.folder ? item.size + (item.size === 1 ? " item" : " itens") : "(?:Hoje|Ontem)";
                return v.indexOf(item.name + ", ") === 0 && !clean(n.raw.getText()) &&
                    new RegExp("^" + meta + "$", "i").test(v.slice(item.name.length + 2));
            });
        });
        if (!titles.length) return null;
        var title = titles[0];
        if (titles.some(function (n) { return !belongs(n, title) && !belongs(title, n); })) {
            stop("Há dois itens com o mesmo nome na tela.");
        }
        var tap = target(title, CLICK, s.h / 5);
        var hold = target(title, LONG_CLICK, s.h / 5);
        var row = tap || hold || title;
        while (row.parent && row.parent.bottom - row.parent.y < s.h / 5 &&
               row.parent.y >= s.line && !row.parent.scroll) row = row.parent;
        var group = s.nodes.filter(function (n) {
            return belongs(n, row) || n.check && n.x > title.x && near(n, row);
        });
        var tags = [];
        group.forEach(function (n) { tags = tags.concat(n.labels); });
        var sizes = [];
        tags.forEach(function (v) {
            var m = /(?:^|, )(\d+) (?:item|itens)$/i.exec(v);
            if (m) sizes.push(+m[1]);
        });
        if (item.folder && item.included && (unique(sizes).length !== 1 || sizes[0] !== item.size)) {
            stop("A quantidade de itens da pasta não confere.");
        }
        if (!item.folder && (sizes.length || tags.some(function (v) { return /^pasta(?:,|$)/i.test(v); }))) {
            stop("Um dos nomes pertence a uma pasta.");
        }
        var checks = group.filter(function (n) { return n.check; });
        if (checks.length > 1) stop("Não consegui distinguir os controles dessa linha.");
        var box = checks.length ? target(checks[0], CLICK, s.h / 5) : null;
        return { tap: box || tap, hold: hold, row: row, title: title, marked: group.some(function (n) { return n.mark; }),
            checkable: checks.length > 0 };
    }

    function resolve(s, items) {
        var rows = items.map(function (item) { return rowFor(s, item); });
        rows.forEach(function (r, i) {
            if (r && rows.some(function (q, j) {
                return q && i !== j && (q.row === r.row || q.tap && q.tap === r.tap);
            })) stop("Dois nomes apontam para o mesmo controle.");
        });
        return rows;
    }
    function scrollPage(s) {
        var lists = s.nodes.filter(function (n) {
            return n.scroll && n.bottom - n.y > s.h * 0.30 && n.right - n.x > s.w * 0.55 &&
                n.bottom > s.line && n.y >= s.line - s.h * 0.04;
        });
        if (lists.length !== 1) stop("Faltam nomes do lote. Confira a lista e volte ao início.");
        perform(lists[0], FORWARD);
        sleep(650);
    }

    function selectBatch(items, useFolder) {
        var s = openLibrary(), picked = [], pages = 0, tries = 0;
        var wanted = batch.files.length + (useFolder ? 1 : 0);
        var rows = resolve(s, items);
        rows.forEach(function (r, i) { if (r && r.marked) picked.push(i); });
        // Se a seleção anterior não é toda identificável, só tentamos sair
        // desse modo por um botão rotulado e só prosseguimos com contador zero.
        if (picked.length !== s.count) {
            var clear = oneButton(s.head.filter(function (n) {
                return has(n, /^(?:Fechar|Cancelar seleção|Sair do modo de seleção|Limpar seleção|Desmarcar tudo|Close)$/i);
            }), s.h / 6);
            if (!s.selecting || !clear) stop("Saia da seleção pelo X e abra o script de novo.");
            perform(clear, CLICK);
            s = waitCount(0, s.count);
            picked = [];
        }
        while (++tries < items.length + 18) {
            s = getPage(picked.length);
            rows = resolve(s, items);
            var next = -1;
            rows.forEach(function (r, i) {
                if (!r) return;
                var chosen = picked.indexOf(i) !== -1;
                if (r.marked && !chosen || r.checkable && r.marked !== chosen) stop("As marcações mudaram.");
                if (!chosen && i < wanted && next < 0) next = i;
            });
            // A pasta pode estar marcada ao abrir. Retire a marca antes de
            // rolar, depois de marcar um arquivo para manter o modo de seleção.
            var extra = picked.indexOf(wanted);
            if (extra !== -1 && (picked.length > 1 || next < 0)) {
                if (!rows[wanted] || !rows[wanted].tap) stop("Não consegui desmarcar a pasta.");
                perform(rows[wanted].tap, CLICK, rows[wanted]);
                picked.splice(extra, 1);
                s = waitCount(picked.length, picked.length + 1);
                continue;
            }
            if (picked.length === wanted && extra === -1) return wanted;
            if (next < 0) {
                if (++pages > 6) stop("Não encontrei todos os nomes em sete telas.");
                scrollPage(s);
                continue;
            }
            var r = rows[next];
            if (!s.selecting && !r.hold) {
                var start = oneButton(s.head.filter(function (n) { return has(n, /^Selecionar$/i); }), s.h / 6);
                if (!start) stop("Abra o modo de seleção e execute novamente.");
                perform(start, CLICK);
                sleep(500);
                if (!getPage(0).selecting) stop("O modo de seleção não abriu.");
                continue;
            }
            perform(s.selecting ? r.tap : r.hold, s.selecting ? CLICK : LONG_CLICK, r);
            picked.push(next);
            var fresh = waitCount(picked.length, picked.length - 1);
            var changed = rowFor(fresh, items[next]);
            if (!changed || changed.checkable && !changed.marked) stop("Não consegui verificar a linha marcada.");
        }
        stop("A seleção não terminou.");
    }

    function trash(s) {
        function outsideList(n) {
            for (; n; n = n.parent) if (n.scroll) return false;
            return true;
        }
        var tools = nodes(s, /^(?:Baixar|Download|Fazer download|Chat|Iniciar chat)$/i).filter(function (n) {
            return outsideList(n) && mid(n) >= s.top + s.h * 0.70;
        });
        var match = s.nodes.filter(function (n) {
            return has(n, labelsDelete) && outsideList(n) && mid(n) >= s.top + 0.70 * s.h &&
                tools.some(function (t) { return near(t, n) && t.x > n.x; });
        });
        return oneButton(match, s.h / 7);
    }

    function confirmation(s, total, allowFolder) {
        if (!s || library(s)) return null;
        var text = [];
        s.nodes.forEach(function (n) { text = text.concat(n.labels); });
        var message = text.join("\n");
        if (/\b(?:contas?|conversas?|chats?|projetos?|histórico|memórias?|espaços?|assinatura)\b/i.test(message)) return null;
        if (!allowFolder && /\bpastas?\b/i.test(message)) return null;
        var qty = /(\d+)\s+(?:arquivos?|itens|item|imagem|imagens|pastas?)\b/gi, m, found = false;
        while ((m = qty.exec(message))) {
            if (+m[1] !== total) return null;
            found = true;
        }
        if (!found && !(/(?:itens|arquivos|imagens) selecionad[oa]s/i.test(message) && /biblioteca/i.test(message))) return null;
        if (!/(?:excluir|apagar|deletar|mover para (?:a )?lixeira)\b/i.test(message)) return null;
        var cancel = oneButton(nodes(s, /^Cancelar$/i), s.h / 2);
        var yes = oneButton(s.nodes.filter(function (n) {
            return has(n, labelsDelete) || has(n, /^(?:Excluir|Apagar) \d+ (?:itens|arquivos|imagens)$/i);
        }), s.h / 2);
        return yes && cancel && cancel !== yes ? yes : null;
    }
    function removeBatch(items, total, allowFolder) {
        sleep(450);
        var s = getPage(total);
        var visible = resolve(s, items);
        visible.forEach(function (r, i) {
            if (r && (r.checkable || r.marked) && r.marked !== (i < total)) stop("A seleção mudou antes de excluir.");
        });
        if (!visible.slice(0, total).some(Boolean)) stop("Nenhum dos itens está visível.");
        var bin = trash(s);
        if (!bin) stop("Itens marcados. Confira a seleção e toque na lixeira.");
        perform(bin, CLICK);
        requested = true;
        for (var i = 0; i < 20; i++) {
            sleep(220);
            var frame = snapshot();
            if (!frame) stop("Confira o resultado no ChatGPT.");
            var page = library(frame);
            if (page && !page.selecting) return;
            var yes = confirmation(frame, total, allowFolder);
            if (yes) {
                sleep(300);
                var stable = snapshot();
                var again = stable && stable.window === frame.window && confirmation(stable, total, allowFolder);
                if (!again) stop("Confira a mensagem no ChatGPT.");
                perform(again, CLICK);
                return;
            }
        }
        stop("Confira a mensagem final no ChatGPT.");
    }

    function run() {
        if (!batch.files.length) {
            var input = dialogs.rawInput("Nomes exatos dos arquivos, um por linha ou separados por |");
            if (!input) return;
            batch.files = String(input).split(/[\r\n|]+/).map(clean).filter(Boolean);
        }
        var names = batch.files.slice();
        if (batch.folder) names.push(batch.folder.name);
        if (!batch.files.length || names.length > 80 || unique(names).length !== names.length ||
            names.some(function (v) { return !v || v !== clean(v) || /[\r\n]/.test(v); })) {
            stop("Use até 80 nomes distintos, sem linhas em branco.");
        }
        var items = batch.files.map(function (name) { return { name: name }; });
        var count = items.length + (items.length === 1 ? " arquivo" : " arquivos");
        var choices = ["Apagar " + count + " sem pastas", "Só selecionar " + count];
        if (batch.folder) {
            var f = batch.folder;
            if (!(f.size >= 0 && Math.floor(f.size) === f.size)) stop("Contagem de pasta inválida.");
            items.push({ name: f.name, folder: true, size: f.size });
            choices.push("Apagar " + count + " e a pasta " + f.name + " (" + f.size + " itens)");
        }
        choices.push("Cancelar");
        var choice = dialogs.select("Biblioteca do ChatGPT · Exclusão em lote", choices);
        if (choice !== 0 && choice !== 1 && !(choice === 2 && batch.folder)) return;
        auto.waitFor(60000);
        var includeFolder = choice === 2;
        if (batch.folder) items[items.length - 1].included = includeFolder;
        var total = selectBatch(items, includeFolder);
        if (choice === 1) {
            toast("Seleção pronta. Nenhum pedido de exclusão enviado.");
            return;
        }
        removeBatch(items, total, includeFolder);
        toast("Pedido enviado ao ChatGPT para " + total + (total === 1 ? " item." : " itens.") + " Confira o resultado.");
    }
    try { run(); }
    catch (e) { toast((requested ? "" : "Exclusão não enviada. ") + (e.message || String(e))); }
})();
