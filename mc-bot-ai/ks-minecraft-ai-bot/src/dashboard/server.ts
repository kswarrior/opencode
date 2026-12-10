import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { Logger } from '../types.js';

export interface DashboardConfig { enabled: boolean; host: string; port: number; token: string; }
export interface DashboardProvider { status(): Record<string, unknown>; control(command: 'pause' | 'resume' | 'stop'): Promise<void> | void; }
class DashboardRequestError extends Error { constructor(readonly status: number, message: string) { super(message); } }

const html = `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>KS Minecraft AI Bot</title><style>
:root{color-scheme:dark;font:14px system-ui;background:#101318;color:#e9edf2}body{max-width:1100px;margin:30px auto;padding:0 16px}h1{font-size:23px}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:12px}.card{background:#1a2029;border:1px solid #2d3744;border-radius:10px;padding:14px;overflow:auto}pre{white-space:pre-wrap;word-break:break-word;color:#cbd5e1}.actions{display:flex;gap:8px;flex-wrap:wrap;margin:14px 0}button{background:#34445a;color:white;border:0;border-radius:7px;padding:9px 14px;cursor:pointer}small{color:#9aa8b8}</style></head><body><h1>KS Minecraft AI Bot</h1><small>Local monitoring dashboard · refreshes every 3 seconds</small><div class="actions"><button onclick="control('pause')">Pause</button><button onclick="control('resume')">Resume</button><button onclick="control('stop')">Emergency stop</button><button onclick="refresh()">Refresh</button></div><div id="state" class="grid"></div><script>
const token=sessionStorage.getItem('ksdash-token')||prompt('Dashboard token (leave blank if not configured)')||'';sessionStorage.setItem('ksdash-token',token);
async function api(path,options={}){const r=await fetch(path,{...options,headers:{'content-type':'application/json','authorization':'Bearer '+token,...(options.headers||{})}});if(!r.ok)throw new Error('HTTP '+r.status);return r.json()}
function card(title,value){const section=document.createElement('section');section.className='card';const heading=document.createElement('b');heading.textContent=title;const pre=document.createElement('pre');pre.textContent=JSON.stringify(value,null,2);section.append(heading,pre);return section}
async function refresh(){try{const d=await api('/api/status');document.getElementById('state').replaceChildren(...[['Bot',d.bot],['Observation',d.observation],['Goals & tasks',d.tasks],['World intelligence',d.world],['Memory & skills',d.memory],['AI model usage',d.aiUsage],['Plugins & controls',d.pluginsAndControls],['Recent logs',d.logs]].map(([title,value])=>card(title,value)))}catch(e){document.getElementById('state').textContent='Dashboard error: '+e.message}}
async function control(command){try{await api('/api/control',{method:'POST',body:JSON.stringify({command})});await refresh()}catch(e){alert(e.message)}}refresh();setInterval(refresh,3000);
</script></body></html>`;

function send(response: ServerResponse, status: number, body: string, contentType = 'application/json'): void {
  response.writeHead(status, { 'content-type': `${contentType}; charset=utf-8`, 'cache-control': 'no-store' });
  response.end(body);
}
function readBody(request: IncomingMessage): Promise<string> {
  return new Promise((resolve, reject) => {
    let body = '';
    let settled = false;
    request.on('data', (chunk: Buffer) => {
      if (settled) return;
      const next = body.length + chunk.length;
      if (next > 8192) {
        settled = true;
        reject(new DashboardRequestError(413, 'request body too large'));
        request.resume();
        return;
      }
      body += chunk.toString('utf8');
    });
    request.on('end', () => { if (!settled) { settled = true; resolve(body); } });
    request.on('error', (error) => { if (!settled) { settled = true; reject(error); } });
  });
}

export class DashboardServer {
  private server: Server | null = null;
  constructor(private readonly config: DashboardConfig, private readonly provider: DashboardProvider, private readonly logger: Logger) {
    if (config.enabled && !['127.0.0.1','::1','localhost'].includes(config.host)) {
      if (config.token.length < 32) {
        throw new Error('DASHBOARD_TOKEN must be at least 32 characters when dashboard binds to a non-loopback address');
      }
    }
  }
  async start(): Promise<void> {
    if (!this.config.enabled || this.server) return;
    this.server = createServer(async (request, response) => {
      try {
        if (request.url === '/' && request.method === 'GET') return send(response, 200, html, 'text/html');
        const authorization = request.headers.authorization || '';
        if (this.config.token && authorization !== `Bearer ${this.config.token}`) return send(response, 401, JSON.stringify({error:'unauthorized'}));
        if (request.url === '/api/status' && request.method === 'GET') return send(response, 200, JSON.stringify(this.provider.status()));
        if (request.url === '/api/control' && request.method === 'POST') {
          const payload = JSON.parse(await readBody(request)) as { command?: string };
          if (!['pause','resume','stop'].includes(String(payload.command))) return send(response, 400, JSON.stringify({error:'invalid_command'}));
          await this.provider.control(payload.command as 'pause'|'resume'|'stop');
          return send(response, 200, JSON.stringify({ok:true}));
        }
        return send(response, 404, JSON.stringify({error:'not_found'}));
      } catch (error) {
        this.logger.warn('Dashboard request failed', error);
        const status = error instanceof DashboardRequestError ? error.status : error instanceof SyntaxError ? 400 : 500;
        const code = status === 413 ? 'request_body_too_large' : status === 400 ? 'invalid_json' : 'request_failed';
        return send(response, status, JSON.stringify({error:code}));
      }
    });
    await new Promise<void>((resolve, reject) => {
      this.server!.once('error', reject);
      this.server!.listen(this.config.port, this.config.host, () => resolve());
    });
    this.logger.info(`Dashboard listening on http://${this.config.host}:${this.config.port}`);
  }
  async close(): Promise<void> {
    if (!this.server) return;
    const server = this.server; this.server = null;
    await new Promise<void>((resolve) => server.close(() => resolve()));
  }
}
