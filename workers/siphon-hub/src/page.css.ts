/** How your Siphon looks in a browser: the app's own black, colours and shapes (assetstore: the app's tokens). */
export const CSS = String.raw`
:root{color-scheme:dark;--bg:#000;--panel:#12161f;--high:#1c2230;--line:#262d3b;--ink:#f1f3f5;--muted:#9ba7b9;--accent:#dcf763;--live:#54b9f5;--good:#35dba6;--bad:#ff8a70;--row:230px;--gap:8px}
*{box-sizing:border-box}
html{background:var(--bg);scrollbar-color:var(--line) transparent}
body{margin:0;background:var(--bg);color:var(--ink);font:500 16px/1.4 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;-webkit-font-smoothing:antialiased;min-height:100vh}
button,input,select{font:inherit;color:inherit}
button{border:0;background:none;padding:0;cursor:pointer}
a{color:inherit}
:focus-visible{outline:2px solid var(--accent);outline-offset:3px}
[hidden]{display:none!important}
svg.i{width:22px;height:22px;fill:currentColor;flex:none}
.top{position:sticky;top:0;z-index:5;padding:18px clamp(16px,3vw,40px) 26px;display:grid;grid-template-columns:1fr minmax(0,680px) 1fr;gap:20px;align-items:center;background:linear-gradient(#000 62%,transparent);pointer-events:none}
.top>*{pointer-events:auto}
.brand svg{height:34px;width:auto;display:block}
.acts{display:flex;gap:8px;justify-content:flex-end}
.round{width:48px;height:48px;border-radius:50%;background:var(--panel);display:grid;place-items:center;transition:background .16s,transform .16s}
.round:hover{background:var(--high)}
.round:active,.main:active,.tile:active{transform:scale(.965)}
.paste{display:flex;align-items:center;height:60px;border-radius:30px;background:var(--panel);padding:6px 6px 6px 22px;gap:8px;transition:background .16s;box-shadow:0 0 0 1px transparent}
.paste:focus-within{background:var(--high)}
.paste input{flex:1;min-width:0;background:none;border:0;outline:0;font-size:17px}
.paste input::placeholder{color:var(--muted)}
.main{height:48px;padding:0 24px;border-radius:24px;background:var(--accent);color:#10130a;font-weight:650;white-space:nowrap;transition:transform .16s,opacity .16s}
.main:disabled{opacity:.35;cursor:default}
.soft{height:48px;padding:0 20px;border-radius:24px;background:var(--high);font-weight:600;white-space:nowrap}
.soft:hover{background:var(--line)}
.how{display:flex;gap:6px;justify-content:center;padding:0 16px 22px;flex-wrap:wrap}
.how label{position:relative}
.how input{position:absolute;opacity:0;inset:0;margin:0;cursor:pointer;width:100%;height:100%}
.how span{display:block;padding:10px 18px;border-radius:22px;color:var(--muted);font-size:15px;transition:background .2s,color .2s}
.how input:checked+span{background:var(--panel);color:var(--ink)}
.how input:focus-visible+span{outline:2px solid var(--accent);outline-offset:2px}
.say{min-height:0;text-align:center;color:var(--bad);padding:0 20px;font-size:15px}
.say:not(:empty){padding-bottom:18px}
.wall{padding:0 clamp(12px,2.4vw,32px) 80px}
.day{font-size:22px;font-weight:650;letter-spacing:-.01em;margin:26px 6px 12px}
.day:first-child{margin-top:0}
.row{display:flex;flex-wrap:wrap;gap:var(--gap)}
.row::after{content:"";flex:1e6 1 0}
.tile{--r:1.4;position:relative;height:var(--row);flex:var(--r) 1 calc(var(--row)*var(--r));max-width:calc(var(--row)*var(--r)*1.5);min-width:120px;border-radius:20px;overflow:hidden;background:var(--panel);text-align:left;transition:transform .16s;display:block}
.tile img,.tile video{width:100%;height:100%;object-fit:cover;display:block;opacity:0;transition:opacity .26s}
.tile .in{opacity:1}
.cap{position:absolute;inset:auto 0 0;padding:44px 16px 13px;background:linear-gradient(transparent,rgba(0,0,0,.78));font-size:15px;font-weight:600;opacity:0;transition:opacity .18s;display:flex;gap:10px;align-items:flex-end}
.cap b{font-weight:600;overflow:hidden;text-overflow:ellipsis;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow-wrap:anywhere;flex:1}
.cap small{color:#d4dae3;font-size:14px;font-weight:500;white-space:nowrap}
.tile:hover .cap,.tile:focus-visible .cap,.tile.named .cap{opacity:1}
.tile.named .cap{background:none}
.play{position:absolute;right:12px;top:12px;width:34px;height:34px;border-radius:50%;background:rgba(0,0,0,.55);display:grid;place-items:center}
.play svg{width:17px;height:17px}
.kind{position:absolute;left:16px;top:16px;display:flex;align-items:center;gap:10px;font-size:26px;font-weight:650;letter-spacing:-.02em;text-transform:uppercase}
.kind svg{width:34px;height:34px}
.coming{cursor:default}
.coming .rise{position:absolute;inset:0;transform:translateY(calc(100% - var(--p,0)*1%));transition:transform .7s cubic-bezier(.4,0,.2,1);background:linear-gradient(168deg,#dcf763 0,#35dba6 34%,#1a9fe8 68%,#4338e8 100%)}
.coming.look .rise{transform:translateY(0);opacity:.0}
.coming .where{position:absolute;left:18px;right:18px;top:16px;font-size:20px;font-weight:650;letter-spacing:-.01em;overflow:hidden;text-overflow:ellipsis;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow-wrap:anywhere;text-shadow:0 1px 14px rgba(0,0,0,.45)}
.coming .now{position:absolute;left:12px;bottom:12px;padding:6px 13px;border-radius:17px;background:rgba(0,0,0,.6);font-size:15px;font-weight:600;font-variant-numeric:tabular-nums}
.rings{position:absolute;inset:0;margin:auto;width:92px;height:92px}
.rings circle{fill:none;stroke-width:3}
.failed .round{position:absolute;right:10px;top:10px;width:40px;height:40px;background:none}
.failed h3{padding-right:34px}
.failed{height:auto;min-height:var(--row);padding:18px;display:flex;flex-direction:column;gap:6px;cursor:default;flex:1.7 1 380px;max-width:560px}
.failed h3{margin:0;font-size:18px;font-weight:650;overflow-wrap:anywhere;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.failed p{margin:0 0 auto;color:var(--muted);font-size:15px}
.failed div{display:flex;gap:8px;flex-wrap:wrap;margin-top:14px}
.empty{display:grid;justify-items:center;text-align:center;padding:9vh 24px;gap:10px}
.empty svg{width:150px;height:150px;margin-bottom:18px}
.empty h1{font-size:34px;letter-spacing:-.02em;font-weight:650;margin:0;max-width:16em;line-height:1.15}
.empty p{color:var(--muted);margin:0;max-width:34em;font-size:17px}
.empty .soft{margin-top:16px}
dialog{border:0;color:var(--ink);background:none;padding:0;max-width:none;max-height:none}
dialog::backdrop{background:rgba(0,0,0,.72)}
#view{width:100vw;height:100dvh;background:#000}
#view .stage{position:absolute;inset:0;display:grid;place-items:center}
#view .stage>*{max-width:100vw;max-height:100dvh;view-transition-name:face}
#view .stage img,#view .stage video{width:100%;height:100dvh;object-fit:contain}
#view .stage audio{width:min(560px,88vw)}
.sheet{width:100%;height:100dvh;border:0;background:#fff;margin-top:0}
.big{display:grid;justify-items:center;gap:18px;font-size:40px;font-weight:650;text-transform:uppercase}
.big svg{width:96px;height:96px}
.bar{position:absolute;left:0;right:0;display:flex;gap:10px;align-items:center;padding:16px clamp(12px,2vw,24px);transition:opacity .2s}
.bar.t{top:0;background:linear-gradient(rgba(0,0,0,.75),transparent);padding-bottom:44px}
.bar.t h2{flex:1;margin:0;font-size:17px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.bar.b{bottom:0;justify-content:center;flex-wrap:wrap;background:linear-gradient(transparent,rgba(0,0,0,.75));padding-top:44px;pointer-events:none}
.bar.b>*{pointer-events:auto;text-decoration:none;display:inline-flex;align-items:center;gap:9px}
.video .bar.b{bottom:64px;background:none}
.bare .bar{opacity:0;pointer-events:none}
.bare .bar *{pointer-events:none}
.turn{position:absolute;top:0;bottom:0;width:14vw;display:flex;align-items:center;padding:0 18px;opacity:0;transition:opacity .18s}
.video .turn{bottom:110px}
.turn:hover,.turn:focus-visible{opacity:1}
.turn.n{right:0;justify-content:flex-end}
.turn i{width:48px;height:48px;border-radius:50%;background:rgba(18,22,31,.8);display:grid;place-items:center}
.ask{color:var(--bad)}
#phones{width:min(520px,calc(100vw - 24px));border-radius:32px;background:var(--panel);padding:26px;margin:auto}
#phones h2{margin:0 0 6px;font-size:26px;letter-spacing:-.02em;font-weight:650}
#phones p{margin:0 0 18px;color:var(--muted)}
.code{display:grid;grid-template-columns:repeat(5,1fr);gap:8px;margin:0 0 14px}
.code b{height:62px;border-radius:16px;background:var(--high);display:grid;place-items:center;font-size:28px;font-weight:650}
.dev{display:flex;align-items:center;gap:14px;padding:14px 0;border-top:1px solid var(--line)}
.dev div{flex:1;min-width:0}
.dev strong{display:block;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.dev small{color:var(--muted);font-size:14px}
.foot{display:flex;gap:8px;margin-top:16px;justify-content:flex-end}
.busy .brand path{animation:run 1.5s ease-in-out infinite}
.busy .brand path:nth-of-type(2){animation-delay:.14s}.busy .brand path:nth-of-type(3){animation-delay:.28s}.busy .brand path:nth-of-type(4){animation-delay:.42s}
.busy .brand path:nth-of-type(n+5){animation:none}
@keyframes run{0%,100%{opacity:1}50%{opacity:.7}}
@keyframes round{to{transform:rotate(360deg)}}
.rings g{transform-origin:50% 50%;animation:round 2.4s linear infinite}
::view-transition-group(face){animation-duration:.34s;animation-timing-function:cubic-bezier(.2,.8,.2,1)}
::view-transition-old(root),::view-transition-new(root){animation-duration:.2s}
@media (max-width:820px){:root{--row:170px;--gap:6px}.top{grid-template-columns:1fr auto;gap:14px 10px;padding-bottom:20px}.paste{grid-column:1/-1;order:3}.tile{border-radius:16px}.cap{font-size:14px;padding:40px 12px 10px}.day{font-size:20px}.turn{display:none}.coming{--r:1.05!important;flex-basis:42%}.coming .where{font-size:17px;left:14px;right:14px;top:13px;-webkit-line-clamp:2}.rings{width:64px;height:64px;top:12px}.how{flex-wrap:nowrap;justify-content:flex-start;overflow-x:auto;scrollbar-width:none;padding-bottom:18px;mask-image:linear-gradient(90deg,transparent,#000 16px,#000 calc(100% - 28px),transparent)}.how span{white-space:nowrap;padding:10px 14px}.empty h1{font-size:28px}}
@media (hover:none){.tile .cap small{display:none}}
@media (prefers-reduced-motion:reduce){*,*::before,*::after,::view-transition-group(*){animation:none!important;transition:none!important}}
`;
