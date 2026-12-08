const api = '/api/v1';
const scenarios = {
    detail: { method: 'GET', path: '/announcements/1024', public: true },
    invalid: { method: 'GET', path: '/announcements/0' },
    missing: { method: 'GET', path: '/announcements/9223372036854775807' },
    guest: { method: 'POST', path: '/guest/draft', body: {} }
};
const errorCodes = new Set(['NOT_IMPLEMENTED', 'INVALID_REQUEST', 'RESOURCE_NOT_FOUND', 'REQUEST_ORIGIN_REJECTED']);
const scenario = document.querySelector('#scenario');
const request = document.querySelector('#request');
const response = document.querySelector('#response');
const status = document.querySelector('#status');
const form = document.querySelector('form');
const send = form.querySelector('button');

function showRequest() {
    const call = scenarios[scenario.value];
    request.textContent = call.method + ' ' + api + call.path + (call.body ? '\n{}' : '');
}

async function showGuestWhenAvailable() {
    try {
        const result = await fetch('/dev/openapi', { credentials: 'omit', cache: 'no-store' });
        const contract = await result.json();
        if (contract.paths?.['/guest/draft']?.post?.responses?.['501']) {
            scenario.add(new Option('비회원 생성 가드 · 501', 'guest'));
        }
    } catch {
        // 공개 상세 검증은 명세 요청과 독립적으로 동작한다.
    }
}

scenario.addEventListener('change', showRequest);
form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const call = scenarios[scenario.value];
    send.disabled = true;
    scenario.disabled = true;
    status.textContent = '요청 중';
    response.textContent = '';
    try {
        const result = await fetch(api + call.path, {
            method: call.method,
            body: call.body ? JSON.stringify(call.body) : undefined,
            headers: call.body ? { 'Content-Type': 'application/json' } : {},
            credentials: 'omit',
            cache: 'no-store',
            redirect: 'error'
        });
        status.textContent = 'HTTP ' + result.status;
        const body = await result.json();
        if (call.public && result.ok) {
            response.textContent = JSON.stringify(body, null, 2);
        } else if (errorCodes.has(body.code)) {
            response.textContent = JSON.stringify({ code: body.code }, null, 2);
        } else {
            response.textContent = '표시할 공개 응답 필드가 없습니다.';
        }
    } catch {
        response.textContent = '응답 본문을 확인할 수 없습니다.';
        if (status.textContent === '요청 중') {
            status.textContent = '요청 실패';
        }
    } finally {
        send.disabled = false;
        scenario.disabled = false;
    }
});
showRequest();
showGuestWhenAvailable();
