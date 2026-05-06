// WebRTC Signaling Server — ws://localhost:8080
// 실행: node server.js
// 의존성: npm install ws

const WebSocket = require('ws')
const wss = new WebSocket.Server({ port: 8080 })

const clients = new Set()

wss.on('connection', (ws) => {
    clients.add(ws)
    console.log(`[+] 클라이언트 연결 (현재 ${clients.size}명)`)

    ws.on('message', (message) => {
        const text = message.toString()
        // 로그 (SDP는 길어서 type만 출력)
        try {
            const { type } = JSON.parse(text)
            console.log(`[→] 브로드캐스트: type=${type}`)
        } catch {
            console.log(`[→] 브로드캐스트: (파싱 불가)`)
        }

        // 본인 제외 전체 브로드캐스트
        clients.forEach((client) => {
            if (client !== ws && client.readyState === WebSocket.OPEN) {
                client.send(text)
            }
        })
    })

    ws.on('close', () => {
        clients.delete(ws)
        console.log(`[-] 클라이언트 종료 (현재 ${clients.size}명)`)
    })

    ws.on('error', (err) => {
        console.error(`[!] 에러: ${err.message}`)
        clients.delete(ws)
    })
})

console.log('시그널링 서버 실행 중: ws://localhost:8080')
console.log('에뮬레이터에서 접속: ws://10.0.2.2:8080')
console.log('실제 기기에서 접속: ws://[이 PC의 IP]:8080')