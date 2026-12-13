// Shared by client.html and agent.html. Local simulators only; every call goes to the real API.
'use strict';

const $ = id => document.getElementById(id);

/** Every write echoes the CSRF cookie the server set when the page loaded. */
function csrfHeader() {
    const cookie = document.cookie.split('; ').find(c => c.startsWith('XSRF-TOKEN='));
    return cookie ? {'X-XSRF-TOKEN': decodeURIComponent(cookie.slice('XSRF-TOKEN='.length))} : {};
}

async function api(method, path, headers, body) {
    const sent = method === 'GET' ? headers : {...headers, ...csrfHeader()};
    const response = await fetch(path, {
        method,
        headers: body ? {...sent, 'Content-Type': 'application/json'} : sent,
        body: body ? JSON.stringify(body) : undefined
    });
    const text = await response.text();
    const data = text ? JSON.parse(text) : null;
    if (!response.ok) throw new Error(`${response.status}: ${data?.error ?? response.statusText}`);
    return data;
}

function report(error) {
    $('error').textContent = error ? String(error.message ?? error) : '';
}

/** Runs an action from a button or form and shows its failure instead of losing it. */
function action(fn) {
    return event => {
        event?.preventDefault();
        report();
        fn(event).catch(report);
    };
}

/**
 * Minimal Centrifugo client (bidirectional JSON protocol). Channels come from the token. On every
 * (re)connect onConnected runs, so whatever was missed is fetched over REST.
 */
function realtime({token, onConnected, onEvent}) {
    let socket, timer, stopped = false;

    async function open() {
        try {
            const {token: jwt} = await token();
            if (stopped) return;
            socket = new WebSocket(`${location.origin.replace(/^http/, 'ws')}/connection/websocket`);
            socket.onopen = () => socket.send(JSON.stringify({id: 1, connect: {token: jwt}}));
            socket.onmessage = message => {
                for (const line of message.data.split('\n').filter(Boolean)) {
                    const reply = JSON.parse(line);
                    if (reply.connect) {
                        $('connection').textContent = 'connected';
                        onConnected();
                    } else if (reply.push?.pub) {
                        onEvent(reply.push.pub.data);
                    } else if (Object.keys(reply).length === 0) {
                        socket.send('{}'); // pong
                    } else if (reply.error) {
                        report(new Error(`realtime: ${reply.error.message}`));
                    }
                }
            };
            socket.onclose = () => retry();
        } catch (error) {
            report(error);
            retry();
        }
    }

    function retry() {
        $('connection').textContent = stopped ? 'disconnected' : 'reconnecting';
        if (!stopped) timer = setTimeout(open, 2000);
    }

    open();
    return {
        stop() {
            stopped = true;
            clearTimeout(timer);
            socket?.close();
        }
    };
}

/** A message list that fetches only what it does not have yet, one fetch at a time. */
function transcript(list, fetchAfter) {
    let last = 0, chain = Promise.resolve();
    const owner = list.dataset.owner = crypto.randomUUID(); // a newer transcript takes the list over

    function show(message) {
        if (message.sequenceNo <= last || list.dataset.owner !== owner) return;
        last = message.sequenceNo;
        const item = document.createElement('li');
        item.className = `${message.senderType.toLowerCase()} ${message.visibility.toLowerCase()}`;
        const note = message.visibility === 'INTERNAL' ? ' (internal note)' : '';
        item.textContent = `#${message.sequenceNo} ${message.senderType}${note}: ${message.content}`;
        list.append(item);
        list.scrollTop = list.scrollHeight;
    }

    return {
        refresh() {
            chain = chain.then(async () => {
                let batch;
                do {
                    batch = await fetchAfter(last);
                    batch.forEach(show);
                } while (batch.length === 200 && list.dataset.owner === owner);
            }).catch(report);
            return chain;
        }
    };
}
