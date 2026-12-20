'use strict';
// Modelo de AccessibilityNodeInfo. Nenhuma operação de rede, conta ou aparelho.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const source = fs.readFileSync(path.resolve(__dirname, '../Kuro-Limpeza.js'), 'utf8');
const preset = '{ files: [], folder: null }';
const pkg = 'com.openai.chatgpt';
const defaults = { files: ['Índice.client', 'Índice', 'Foto azul'], folder: { name: 'Coleção', size: 12 } };

function run(opts = {}) {
    const batch = opts.batch || defaults;
    const files = batch.files, folder = batch.folder;
    const entries = opts.pages || [[...(folder ? [folder.name] : []), ...files, 'Outro']];
    let marked = new Set(opts.marked || []), page = 0, dialog = false, didConfirm = false;
    let active = opts.pkg || pkg, window = 3, actions = [], requests = [], notes = [];
    let selecting = marked.size > 0, delays = 0, opened = 0, beforeSend = false;
    function node(t, x, y, w, h, attributes = {}, children = []) {
        const owner = active, id = window;
        return {
            getPackageName: () => owner, getWindowId: () => id,
            getBoundsInScreen: b => Object.assign(b, {left:x, top:y, right:x+w, bottom:y+h}),
            getText: () => t, getContentDescription: () => attributes.desc ?? null,
            isEnabled: () => !attributes.disabled, isPassword: () => false,
            isVisibleToUser: () => true, isClickable: () => !!attributes.tap,
            isLongClickable: () => !!attributes.hold, isScrollable: () => !!attributes.scroll,
            isCheckable: () => !!attributes.box, isChecked: () => !!attributes.checked,
            isSelected: () => !!attributes.selected, getChildCount: () => children.length,
            getChild: k => children[k], refresh: () => id === window && owner === active && !attributes.stale,
            performAction(a) {
                const f = {16:attributes.tap, 32:attributes.hold, 4096:attributes.scroll}[a];
                if (!f) return false;
                actions.push([a, attributes.desc || t]);
                return f() !== false;
            }
        };
    }
    function tree() {
        const root = children => node('', 0, 0, 690, 1536, {}, children);
        if (dialog) {
            const ask = opts.ask ?? ('Excluir ' + marked.size + ' itens da biblioteca?');
            return root([
                node(ask, 40, 740, 590, 52),
                node('Cancelar', 230, 940, 140, 50, {tap: () => { throw Error('cancel unexpected'); }}),
                node(opts.yes || 'Excluir', 410, 940, 130, 50, {tap: () => { didConfirm=true; dialog=false; }})
            ]);
        }
        const count = marked.size + (opts.badCount && marked.size ? 1 : 0);
        const top = [
            node(selecting ? count + ' selecionados' : 'Biblioteca', 205, 90, 275, 60),
            node('Tudo', 32, 180, 110, 65, { selected: !opts.wrongTab }),
            node('Imagens', 171, 190, 115, 40, { selected: opts.wrongTab }),
            node('Arquivos', 330, 190, 132, 40)
        ];
        if (selecting && !opts.noReset) top.push(node('', 585, 73, 71, 71, {desc:'Fechar', tap: () => {
            marked.clear(); selecting = false;
        }}));
        if (!selecting && opts.button) top.push(node('Selecionar', 520, 80, 135, 66, {tap: () => { selecting=true; }}));
        const rows = entries[page].map((name, i) => {
            const y = 275 + 110*i;
            const size = opts.size ?? folder?.size;
            const meta = name === folder?.name || name === opts.hiddenFolder ? size + ' itens' : 'Ontem';
            function toggle() {
                if (opts.stuck) return;
                if (marked.has(name)) marked.delete(name);
                else marked.add(name);
                selecting = marked.size > 0;
                if (opts.switchApp) active = 'outro.app';
                if (opts.switchWindow) window++;
            }
            const flags = {
                tap: () => { if (!selecting) throw Error('file opened'); toggle(); },
                hold: opts.button ? null : toggle,
                stale: opts.stale === name,
                selected: opts.merged && !opts.noChecks && marked.has(name)
            };
            if (opts.merged) return node('', 20, y, 650, 104, {...flags, desc:name + ', ' + meta});
            const body = [node(name, 114, y+15, 455, 30), node(meta, 114, y+54, 140, 30)];
            if (selecting && !opts.noChecks) body.push(node('', 625, y+31, 40, 40, {
                box:true, checked:marked.has(name), tap:toggle
            }));
            return node('', 20, y, 650, 104, flags, body);
        });
        top.push(node('', 0, 260, 690, 1250, {
            scroll: () => { if (page+1 >= entries.length) return false; page++; }
        }, rows));
        if (selecting) {
            top.push(node('', 50, 1370, 69, 80, {
                desc: opts.bin || 'Excluir', tap: () => {
                    requests.push([...marked]);
                    if (opts.direct) { marked.clear(); selecting=false; return; }
                    dialog = true; window++;
                }
            }));
            top.push(node('', 122, 1370, 69, 80, {desc:'Baixar', disabled:true}));
            top.push(node('Chat', 468, 1370, 196, 80, {disabled:true}));
        }
        return root(top);
    }
    const testSource = opts.prepared || (opts.generic ? source : source.replace(preset, () => JSON.stringify(batch)));
    const environment = {
        android: {graphics: {Rect: class Rect {}}},
        auto: {service: {getRootInActiveWindow: tree}, waitFor: () => {}},
        dialogs: {select: () => opts.choice ?? 0, rawInput: () => opts.input},
        app: {launchPackage: p => { assert.equal(p,pkg); opened++; }},
        toast: s => notes.push(s),
        sleep: ms => {
            if (++delays > 240) throw Error('too many delays');
            if (ms === 450 && marked.size === files.length && opts.replaceAtEnd && !beforeSend) {
                beforeSend = true; marked.delete(files[0]); marked.add('Outro');
            }
        }
    };
    vm.runInNewContext(testSource, environment, {timeout: 2000});
    return { actions, requests, marked: [...marked], didConfirm, notes, opened, page };
}
module.exports = {run};

function sentOnly(result, expected) {
    assert.equal(result.requests.length, 1, result.notes.join(' '));
    assert.deepEqual(result.requests[0].sort(), [...expected].sort());
}
function noDelete(result) {
    assert.equal(result.requests.length, 0, result.notes.join(' '));
    assert.equal(result.didConfirm, false);
}
test('inicia com toque longo e exclui apenas os nomes completos', () => {
    const r = run();
    sentOnly(r, defaults.files);
    assert.equal(r.actions[0][0], 32);
    assert.equal(r.didConfirm, true);
});
test('pasta pré-marcada é desmarcada mesmo com 1 selecionados', () => {
    const r = run({marked:['Coleção']});
    sentOnly(r, defaults.files);
    assert.equal(r.didConfirm, true);
});
test('inclusão explícita da pasta valida a quantidade', () => {
    sentOnly(run({choice:2, marked:['Coleção']}), defaults.files.concat('Coleção'));
    noDelete(run({choice:2,size:13}));
    sentOnly(run({choice:0,size:13,marked:['Coleção']}),defaults.files);
});
test('confere a quantidade também no botão de exclusão', () => {
    assert.equal(run({yes:'Excluir 3 itens'}).didConfirm,true);
    assert.equal(run({yes:'Excluir 4 itens'}).didConfirm,false);
});
test('não confunde um sufixo literal do nome com a data de uma descrição', () => {
    noDelete(run({pages:[['Índice.client','Índice, Ontem','Foto azul']]}));
});
test('modo de seleção e cancelamento nunca tocam na lixeira', () => {
    const r = run({choice:1});
    noDelete(r);
    assert.deepEqual(r.marked, defaults.files);
    for (const choice of [-1, 3]) assert.equal(run({choice}).actions.length, 0);
});
test('botão Selecionar e árvore do Compose com metadados unidos', () => {
    sentOnly(run({button:true, merged:true}), defaults.files);
});
test('aceita rolagem da lista e ignora nomes parecidos', () => {
    const pages = [['Coleção', 'Índice.client.bak', 'Índice'], ['Índice.client', 'Foto azul']];
    const r = run({pages,marked:['Coleção']});
    sentOnly(r, defaults.files);
    assert.equal(r.page,1);
});
test('uma seleção anterior desconhecida exige zerar ou parar', () => {
    sentOnly(run({marked:['Outro']}),defaults.files);
    noDelete(run({marked:['Outro'],noReset:true}));
});
test('a versão pública recebe os nomes sem gravá-los', () => {
    sentOnly(run({generic:true, input:'Índice|Foto azul'}),['Índice','Foto azul']);
    noDelete(run({generic:true, input:'Índice|Índice'}));
    noDelete(run({generic:true, input:''}));
});
test('não exige marca visual se o contador confirma cada toque partindo do zero', () => {
    sentOnly(run({noChecks:true}), defaults.files);
});
test('não repete a lixeira se o app exclui sem diálogo', () => {
    const r = run({direct:true});
    sentOnly(r,defaults.files);
    assert.equal(r.didConfirm,false);
});
for (const [label, opts] of Object.entries({
    'outro aplicativo': {pkg:'com.outro'},
    'filtro diferente': {wrongTab:true},
    'troca de app': {switchApp:true},
    'troca de janela': {switchWindow:true},
    'nome ausente': {pages:[['Índice','Foto azul','Índice.client.zip']]},
    'nome repetido na tela': {pages:[['Índice','Índice',...defaults.files]]},
    'pasta com nome de arquivo': {hiddenFolder:'Índice'},
    'contador divergente': {badCount:true},
    'toque sem efeito': {stuck:true},
    'nó inválido': {stale:'Índice'},
    'lixeira sem rótulo conhecido': {bin:'Menu'},
    'substituição com a mesma quantidade': {replaceAtEnd:true}
})) test('bloqueia exclusão com ' + label, () => noDelete(run(opts)));
for (const ask of ['Excluir 2 itens?', 'Excluir conversa com 3 arquivos?', 'Excluir 3 pastas?', 'Tem certeza?']) {
    test('deixa a confirmação desconhecida na tela, ' + ask, () => {
        const r = run({ask});
        sentOnly(r, defaults.files);
        assert.equal(r.didConfirm,false);
    });
}
