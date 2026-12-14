import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Check, Copy, Download, Monitor, RotateCw, Smartphone } from 'lucide-react';

type Orientation = 'landscape' | 'portrait';
type ViewMode = 'render' | 'source';

const PANEL_PATH = '/editions/quiet-alternating.html';
const ERLANGEN_OPEN_METEO =
  'https://api.open-meteo.com/v1/forecast?latitude=49.5897&longitude=11.0078&current=temperature_2m,apparent_temperature,is_day,weather_code,wind_speed_10m&hourly=temperature_2m,precipitation_probability,weather_code,is_day&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset&timezone=Europe%2FBerlin';

export default function App() {
  const [rawHtml, setRawHtml] = useState<string>('');
  const [weather, setWeather] = useState<Record<string, unknown> | null>(null);
  const [orientation, setOrientation] = useState<Orientation>('landscape');
  const [viewMode, setViewMode] = useState<ViewMode>('render');
  const [copied, setCopied] = useState<boolean>(false);
  const [luxSim, setLuxSim] = useState<number | null>(null);
  const [sensorTick, setSensorTick] = useState<number>(0);
  const iframeRef = useRef<HTMLIFrameElement | null>(null);

  useEffect(() => {
    let alive = true;
    fetch(PANEL_PATH, { cache: 'no-store' })
      .then((r) => (r.ok ? r.text() : ''))
      .then((text) => {
        if (alive && text) setRawHtml(text);
      })
      .catch(() => {});

    fetch(ERLANGEN_OPEN_METEO)
      .then((r) => (r.ok ? r.json() : null))
      .then((data) => {
        if (alive && data) setWeather(data);
      })
      .catch(() => {});

    return () => {
      alive = false;
    };
  }, []);

  useEffect(() => {
    if (luxSim === null) return;
    const id = setInterval(() => setSensorTick((t) => t + 1), 30000);
    return () => clearInterval(id);
  }, [luxSim]);

  const summaryPayload = useMemo(
    () => ({
      city: 'Erlangen',
      idle_seconds: 120,
      frame_url: '',
      frame_album: null,
      down: [],
      sensor: luxSim === null ? null : { lux: luxSim, ts: Math.floor(Date.now() / 1000) },
      weather,
    }),
    [weather, luxSim, sensorTick],
  );

  useEffect(() => {
    const win = iframeRef.current?.contentWindow;
    if (win) {
      win.postMessage({ type: 'polaris-preview-summary', payload: summaryPayload }, '*');
    }
  }, [summaryPayload]);

  useEffect(() => {
    const onMsg = (e: MessageEvent) => {
      if (e.data && e.data.type === 'polaris-preview-rotate') {
        const to = String(e.data.to);
        setOrientation(to === '0' || to === '2' ? 'portrait' : 'landscape');
      }
    };
    window.addEventListener('message', onMsg);
    return () => window.removeEventListener('message', onMsg);
  }, []);

  const renderDoc = useMemo(() => {
    if (!rawHtml) return '';
    const initialJson = JSON.stringify(summaryPayload).replace(/</g, '\\u003c');
    const bridge = `<script>
(function(){
  var latestSummary = ${initialJson};
  var origFetch = window.fetch.bind(window);
  window.addEventListener('message', function(e){
    if(e.data && e.data.type === 'polaris-preview-summary'){
      latestSummary = e.data.payload;
      if(typeof window.__polarisReload === 'function') window.__polarisReload();
    }
  });
  window.fetch = function(url, opts){
    var u = typeof url === 'string' ? url : (url && url.url) || '';
    if(u.indexOf('/api/panel/summary') === 0){
      return Promise.resolve(new Response(JSON.stringify(latestSummary), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      }));
    }
    if(u.indexOf('/api/panel/rotate') === 0){
      var m = u.match(/to=(\\d)/);
      if(m) window.parent.postMessage({ type: 'polaris-preview-rotate', to: m[1] }, '*');
      return Promise.resolve(new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      }));
    }
    if(u === '/panel'){
      return Promise.resolve(new Response('preview', { status: 200 }));
    }
    return origFetch(url, opts);
  };
})();
</script>`;

    return rawHtml
      .replace('<script>', bridge + '\n<script>')
      .replace('window.polarisPanel = {', 'window.__polarisReload = load;\n  window.polarisPanel = {');
  }, [rawHtml]);

  const handleDownload = useCallback(() => {
    if (!rawHtml) return;
    const blob = new Blob([rawHtml], { type: 'text/html;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'panel.html';
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  }, [rawHtml]);

  const handleCopy = useCallback(async () => {
    if (!rawHtml) return;
    try {
      await navigator.clipboard.writeText(rawHtml);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      // Clipboard blocked
    }
  }, [rawHtml]);

  const dims = orientation === 'landscape' ? { w: 755, h: 384 } : { w: 384, h: 755 };

  return (
    <div className="min-h-screen bg-[#07090D] text-slate-100 flex flex-col">
      {/* Three-Zone Top Bar */}
      <header className="border-b border-white/10 px-6 py-3.5 flex items-center justify-between gap-8">
        <span className="text-base font-semibold tracking-tight text-white whitespace-nowrap shrink-0">
          Quiet Alternating Panel
        </span>

        <nav className="flex items-center gap-6 text-xs font-medium" aria-label="View mode">
          <button
            type="button"
            onClick={() => setViewMode('render')}
            className={`whitespace-nowrap shrink-0 pb-0.5 transition-colors ${
              viewMode === 'render'
                ? 'text-amber-300 border-b border-amber-300'
                : 'text-slate-400 hover:text-white'
            }`}
          >
            Live Device Render
          </button>
          <button
            type="button"
            onClick={() => setViewMode('source')}
            className={`whitespace-nowrap shrink-0 pb-0.5 transition-colors ${
              viewMode === 'source'
                ? 'text-amber-300 border-b border-amber-300'
                : 'text-slate-400 hover:text-white'
            }`}
          >
            HTML Source
          </button>
        </nav>

        <button
          type="button"
          onClick={handleDownload}
          disabled={!rawHtml}
          className="px-4 py-2 text-xs font-semibold rounded-lg bg-amber-300 hover:bg-amber-200 disabled:opacity-40 text-slate-950 flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0"
        >
          <Download className="w-3.5 h-3.5" />
          Download panel.html
        </button>
      </header>

      {/* Main Stage */}
      <main className="flex-1 flex flex-col items-center justify-center px-6 py-6 gap-5">
        <div className="w-full max-w-4xl flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-lg font-medium text-white tracking-tight">
              30s Minimal Clock ↔ 10s Weather Glance
            </h1>
            <p className="text-xs text-slate-400 mt-0.5">
              OnePlus 6T (<span className="tabular-nums">{dims.w}×{dims.h} CSS px</span>) · Tap screen to switch · Hold screen or pull top handle for controls
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <div className="flex items-center rounded-lg bg-white/5 border border-white/10 p-0.5 text-[11px]" role="group" aria-label="Simulate room light sensor">
              {(
                [
                  { label: 'Auto', val: null },
                  { label: 'Day 350lx', val: 350 },
                  { label: 'Dim 18lx', val: 18 },
                  { label: 'Dark 2lx', val: 2 },
                  { label: 'Pitch 0lx', val: 0 },
                ] as const
              ).map((preset) => (
                <button
                  key={preset.label}
                  type="button"
                  onClick={() => setLuxSim(preset.val)}
                  className={`px-2 py-1 rounded-md transition-colors whitespace-nowrap ${
                    luxSim === preset.val
                      ? 'bg-amber-300/20 text-amber-300 font-medium'
                      : 'text-slate-400 hover:text-white'
                  }`}
                >
                  {preset.label}
                </button>
              ))}
            </div>

            <button
              type="button"
              onClick={() => setOrientation((o) => (o === 'landscape' ? 'portrait' : 'landscape'))}
              className="px-3 py-1.5 text-xs font-medium rounded-lg bg-white/5 hover:bg-white/10 border border-white/10 text-slate-200 flex items-center gap-1.5 whitespace-nowrap shrink-0"
            >
              {orientation === 'landscape' ? (
                <Monitor className="w-3.5 h-3.5 text-amber-300" />
              ) : (
                <Smartphone className="w-3.5 h-3.5 text-amber-300" />
              )}
              {orientation === 'landscape' ? 'Landscape' : 'Portrait'}
              <RotateCw className="w-3 h-3 text-slate-400" />
            </button>

            <button
              type="button"
              onClick={handleCopy}
              disabled={!rawHtml}
              className="px-3 py-1.5 text-xs font-medium rounded-lg bg-white/5 hover:bg-white/10 border border-white/10 text-slate-200 flex items-center gap-1.5 whitespace-nowrap shrink-0"
            >
              {copied ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
              {copied ? 'Copied' : 'Copy HTML'}
            </button>
          </div>
        </div>

        {viewMode === 'render' ? (
          <div className="max-w-full overflow-auto py-1">
            <div
              className="rounded-[28px] p-3 bg-[#12151C] border border-white/15 shadow-[0_24px_80px_rgba(0,0,0,0.85)] transition-all duration-300"
              style={{ width: dims.w + 26, height: dims.h + 26 }}
            >
              <div
                className="rounded-[18px] overflow-hidden bg-black border border-white/10"
                style={{ width: dims.w, height: dims.h }}
              >
                {renderDoc ? (
                  <iframe
                    ref={iframeRef}
                    title="Quiet Alternating OnePlus 6T Preview"
                    srcDoc={renderDoc}
                    onLoad={() => {
                      iframeRef.current?.contentWindow?.postMessage(
                        { type: 'polaris-preview-summary', payload: summaryPayload },
                        '*',
                      );
                    }}
                    className="w-full h-full border-0 block"
                  />
                ) : (
                  <div className="w-full h-full flex items-center justify-center text-xs text-slate-500">
                    Loading panel...
                  </div>
                )}
              </div>
            </div>
          </div>
        ) : (
          <div className="w-full max-w-4xl rounded-xl border border-white/10 bg-[#0D1017] overflow-hidden">
            <div className="px-4 py-2.5 border-b border-white/10 flex items-center justify-between text-xs text-slate-400">
              <span>panel.html · Self-contained single file</span>
              <span className="tabular-nums">{rawHtml.split('\n').length} lines</span>
            </div>
            <pre className="p-4 text-xs leading-relaxed text-slate-200 overflow-auto max-h-[64vh] font-mono">
              <code>{rawHtml}</code>
            </pre>
          </div>
        )}
      </main>
    </div>
  );
}
