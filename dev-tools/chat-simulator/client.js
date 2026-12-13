'use strict';

// Kept per browser tab, so a refresh shows the same conversation and two tabs are two customers
let session = JSON.parse(sessionStorage.getItem('chat') ?? 'null');
let link, messages;

const headers = () => ({'X-Tenant-Key': session.tenant, 'X-Visitor-Token': session.visitorToken});
const base = () => `/chat/visitor/conversations/${session.conversationId}`;

async function refresh() {
    await messages.refresh();
    const conversation = await api('GET', base(), headers());
    $('state').textContent = `${conversation.status} / ${conversation.assignmentStatus}`;
}

function connect() {
    link?.stop();
    link = realtime({
        token: () => api('GET', `${base()}/realtime-token`, headers()),
        onConnected: () => refresh().catch(report),
        onEvent: () => refresh().catch(report)
    });
}

async function show() {
    $('start').hidden = true;
    $('chat').hidden = false;
    $('conversation').textContent = session.conversationId;
    $('messages').replaceChildren();
    messages = transcript($('messages'), after => api('GET', `${base()}/messages?after=${after}`, headers()));
    await refresh();
    connect();
}

$('inbox').value = new URLSearchParams(location.search).get('inbox') ?? '';

$('start').onsubmit = action(async () => {
    const tenant = $('tenant').value;
    const started = await api('POST', '/chat/visitor/conversations', {'X-Tenant-Key': tenant}, {
        inboxId: $('inbox').value, displayName: $('name').value, message: $('first').value,
        clientMessageId: crypto.randomUUID()
    });
    session = {tenant, conversationId: started.conversationId, visitorToken: started.visitorToken};
    sessionStorage.setItem('chat', JSON.stringify(session));
    await show();
});

$('send').onsubmit = action(async () => {
    await api('POST', `${base()}/messages`, headers(),
        {content: $('text').value, clientMessageId: crypto.randomUUID()});
    $('text').value = '';
    await refresh();
});

$('reconnect').onclick = action(async () => connect());
$('leave').onclick = () => {
    link?.stop();
    sessionStorage.removeItem('chat');
    location.reload();
};

if (session) show().catch(report);
