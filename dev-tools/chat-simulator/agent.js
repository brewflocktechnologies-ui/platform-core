'use strict';

let session, selected, messages, link;

const headers = () => ({'X-Tenant-Key': session.tenant, 'X-Agent-Id': session.agentId});
const call = (method, path, body) => api(method, `/chat/agent${path}`, headers(), body);

function entry(conversation, label, onClick) {
    const item = document.createElement('li');
    const button = document.createElement('button');
    button.type = 'button';
    button.textContent = `${label}: ${conversation.contactName}`;
    button.onclick = action(onClick);
    item.append(button);
    return item;
}

async function refresh() {
    const [me, queue, assigned] = await Promise.all(
        [call('GET', '/me'), call('GET', '/queue'), call('GET', '/conversations')]);
    $('availability').textContent = me.availability;
    $('capacity').textContent = `${me.activeCount} of ${me.maxActive}`;
    $('queue').replaceChildren(...queue.map(c => entry(c, 'Claim', async () => {
        await call('POST', `/conversations/${c.id}/claim`);
        await refresh();
    })));
    $('assigned').replaceChildren(...assigned.map(c => entry(c, 'Open', async () => open(c))));
    if (selected && !assigned.some(c => c.id === selected)) close();
    if (selected) await messages.refresh();
}

async function open(conversation) {
    selected = conversation.id;
    $('chat').hidden = false;
    $('contact').textContent = conversation.contactName;
    $('messages').replaceChildren();
    messages = transcript($('messages'), after => call('GET', `/conversations/${conversation.id}/messages?after=${after}`));
    await messages.refresh();
}

function close() {
    selected = undefined;
    $('chat').hidden = true;
}

async function signIn() {
    await refresh();
    sessionStorage.setItem('agent', JSON.stringify(session));
    $('signin').hidden = true;
    $('desk').hidden = false;
    link?.stop();
    link = realtime({
        token: () => call('GET', '/realtime-token'),
        onConnected: () => refresh().catch(report),
        onEvent: () => refresh().catch(report)
    });
}

$('signin').onsubmit = action(async () => {
    session = {tenant: $('tenant').value, agentId: $('agent').value};
    await signIn();
});
$('online').onclick = action(async () => {
    await call('PUT', '/status', {availability: 'ONLINE'});
    await refresh();
});
$('offline').onclick = action(async () => {
    await call('PUT', '/status', {availability: 'OFFLINE'});
    await refresh();
});
$('send').onsubmit = action(async () => {
    await call('POST', `/conversations/${selected}/messages`, {
        content: $('text').value, clientMessageId: crypto.randomUUID(),
        visibility: $('internal').checked ? 'INTERNAL' : 'PUBLIC'
    });
    $('text').value = '';
    await messages.refresh();
});
$('resolve').onclick = action(async () => {
    await call('POST', `/conversations/${selected}/resolve`);
    close();
    await refresh();
});

$('agent').value = new URLSearchParams(location.search).get('agent') ?? '';
session = JSON.parse(sessionStorage.getItem('agent') ?? 'null');
if (session) signIn().catch(report);
