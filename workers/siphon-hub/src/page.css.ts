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
.mine{display:flex;flex:none;white-space:nowrap;align-items:center;gap:7px;padding:10px 18px 10px 14px;margin-left:10px;border-radius:22px;color:var(--muted);font-size:15px;transition:background .2s,color .2s}.mine svg{width:19px;height:19px}.mine[aria-pressed=true]{background:var(--accent);color:#000;font-weight:600}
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
.phoned{max-width:440px;min-height:0;padding-left:66px}.phoned span{position:absolute;left:20px;top:20px}.phoned span svg{width:30px;height:30px;color:var(--accent)}.phoned .now{font-variant-numeric:tabular-nums}
.points{max-width:640px;flex-grow:2}.points section{display:grid;gap:8px;margin-top:14px}.points section>*{display:grid;grid-template-columns:1fr 24px;column-gap:14px;text-align:left;text-decoration:none;color:inherit;padding:11px 16px;border-radius:18px;background:var(--high)}.points section svg{grid-area:1/2/3/3;align-self:center;width:22px;height:22px}.points section>:hover{background:#2b3444}.points section button:disabled{opacity:.5}.points b,.points small{min-width:0}.points b{font-weight:600;font-size:16px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.points small{font-size:14px;color:var(--muted)}
.failed div{display:flex;gap:8px;flex-wrap:wrap;margin-top:14px}
.empty{display:grid;justify-items:center;text-align:center;padding:9vh 24px;gap:10px}
.empty svg{width:150px;height:150px;margin-bottom:18px}
.empty h1{font-size:34px;letter-spacing:-.02em;font-weight:650;margin:0;max-width:16em;line-height:1.15}
.empty p{color:var(--muted);margin:0;max-width:34em;font-size:17px}
.empty .soft{margin-top:16px}
dialog{border:0;color:var(--ink);background:none;padding:0;max-width:none;max-height:none}
dialog::backdrop{background:rgba(0,0,0,.72)}
#view{width:100vw;height:100dvh;background:#000;overflow:hidden;user-select:none;-webkit-user-select:none}
#view .stage{position:absolute;inset:0;display:grid;grid-template:100%/100%;place-items:center;touch-action:none;outline:0;transition:bottom .26s}
.broken .keys .c,.broken .keys .l{visibility:hidden}
#view.near .stage{cursor:grab}
#view .stage>*{view-transition-name:face}
#view .stage img,#view .stage video{width:100%;height:100%;object-fit:contain}
#view .stage audio,#view.sound .stage video{display:none}
.sheet{width:100vw;height:calc(100dvh - 190px);border:0;background:#fff;margin-top:-96px}
.big{display:grid;justify-items:center;gap:18px;font-size:54px;font-weight:700;text-transform:uppercase;margin-bottom:180px}
.big svg{width:96px;height:96px}
.disc{position:relative;width:min(380px,44vh,82vw);aspect-ratio:1;border-radius:40px;background:var(--panel);display:grid;place-items:center;margin-bottom:210px;overflow:hidden}
.disc{container-type:size}.disc i{position:absolute;inset:calc(14% + var(--n)*9%);border-radius:50%;border:5.5cqw solid}
.disc i:nth-of-type(1){--n:0;border-color:#4338e8}.disc i:nth-of-type(2){--n:1;border-color:#1a9fe8}.disc i:nth-of-type(3){--n:2;border-color:#35dba6}.disc i:nth-of-type(4){--n:3;border-color:#dcf763}
#view.sound:not(.still) .disc i{animation:swell 2.6s ease-in-out infinite;animation-delay:calc(var(--n)*-.32s)}
@keyframes swell{50%{transform:scale(.955);opacity:.62}}
.dark{background:rgba(0,0,0,.72)}.dark:hover{background:rgba(28,34,48,.9)}
.none{background:transparent;width:60px;height:60px;border-radius:50%;display:grid;place-items:center}.none:hover{background:rgba(255,255,255,.09)}
.none svg{width:28px;height:28px}
.bar{position:absolute;inset:0 0 auto;display:flex;gap:12px;align-items:center;padding:14px 20px;transition:opacity .2s;pointer-events:none}
.bar>*{pointer-events:auto}
.who{flex:1;min-width:0;visibility:hidden}.picture .who{visibility:visible}
.who h2,.said h2{margin:0;overflow:hidden;text-overflow:ellipsis}
.who h2{font-size:16px;line-height:1.3;font-weight:650;white-space:nowrap}
.who p{margin:0;font-size:14px;color:var(--muted)}
.rate{height:48px;min-width:56px;padding:0 14px;border-radius:24px;background:rgba(0,0,0,.72);font-size:16px;font-weight:700;font-variant-numeric:tabular-nums}
.rate.on{background:var(--ink);color:#000}
.deck{position:absolute;inset:auto 0 0;padding:120px clamp(20px,3vw,48px) 22px;display:grid;gap:12px;background:linear-gradient(transparent,rgba(0,0,0,.62) 34%,rgba(0,0,0,.9));transition:opacity .2s;pointer-events:none}
.deck>*{pointer-events:auto}
.said h2{font-size:24px;line-height:1.2;font-weight:650;letter-spacing:-.02em;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;max-width:24em}
.said p{margin:4px 0 0;color:#c9d1dc;font-size:16px}
.picture .said{display:none}
.facts{background:var(--panel);border-radius:24px;padding:16px 18px;font-size:15px;color:var(--muted);max-width:34em}
.facts p{margin:0 0 4px;overflow-wrap:anywhere}.facts p:first-child{color:var(--ink)}.facts a{color:var(--accent);font-weight:600;text-decoration:none}
.plays{display:grid;gap:0}
.line{--p:0;position:relative;height:36px;cursor:pointer;touch-action:none;outline-offset:-4px;border-radius:18px}
.line::before,.line i{content:"";position:absolute;left:0;top:50%;height:7px;border-radius:4px;transform:translateY(-50%)}
.line::before{right:0;background:rgba(255,255,255,.26)}.line i{width:calc(var(--p)*100%);background:var(--accent)}
.line b{position:absolute;left:calc(var(--p)*100%);top:50%;width:6px;height:28px;margin:-14px 0 0 -3px;border-radius:3px;background:var(--ink);box-shadow:0 0 0 4px #000}
.time{display:flex;justify-content:space-between;font-size:14px;font-weight:600;color:#c9d1dc;font-variant-numeric:tabular-nums}
.keys{display:grid;grid-template-columns:1fr auto 1fr;align-items:center;gap:20px}
.picture .keys .c,.picture .keys .l,.file .keys .c,.file .keys .l{visibility:hidden}
.keys>div{display:flex;align-items:center}.keys .c{gap:26px}.keys .l{gap:6px}
.go{width:78px;height:78px;border-radius:50%;background:var(--ink);color:#000;display:grid;place-items:center;transition:transform .16s}
.go:active{transform:scale(.965)}.go svg{width:34px;height:34px}
.loud{--v:1;position:relative;width:104px;height:36px;cursor:pointer;touch-action:none}
.loud::before,.loud i{content:"";position:absolute;left:0;top:50%;height:5px;border-radius:3px;transform:translateY(-50%)}
.loud::before{right:0;background:rgba(255,255,255,.26)}.loud i{width:calc(var(--v)*100%);background:var(--ink)}
.keys .acts{justify-content:flex-end;gap:10px}
.act{display:grid;justify-items:center;gap:5px;min-width:98px;padding:13px 10px;border-radius:26px;background:var(--panel);font-size:14px;font-weight:650;text-decoration:none;transition:background .16s,transform .16s}
.act:hover{background:var(--high)}.act:active{transform:scale(.965)}.act svg{width:25px;height:25px}
.full .acts,.full .said{display:none}
.pace{display:grid;justify-items:center;width:min(520px,100%);margin:0 auto}
.pace b{font-size:58px;line-height:1.15;font-weight:650;letter-spacing:-.03em;font-variant-numeric:tabular-nums}
#dial{width:100%;height:128px;cursor:grab;touch-action:none;border-radius:24px}#dial:active,#strip:active{cursor:grabbing}
#strip{width:min(720px,92vw);height:104px;margin:6px 0 14px;cursor:grab;touch-action:none}
.under{display:flex;gap:10px}.under .round{background:var(--high)}.under .soft:disabled{opacity:.35;cursor:default}
.deck.pacing>:not(.pace){display:none}
.pill{position:absolute;z-index:3;display:flex;align-items:center;gap:8px;padding:12px 18px;border-radius:24px;background:rgba(0,0,0,.72);font-size:17px;font-weight:650;pointer-events:none}
.pill svg{width:22px;height:22px}.pill.top{top:18px;left:50%;translate:-50% 0;font-size:15px;font-weight:500}.pill.top b{font-size:18px}
.pill.side{top:50%;left:86px;translate:0 -50%}.pill.side.r{left:auto;right:86px}
.bare{cursor:none}.bare .bar,.bare .deck,.bare .turn,.holding .bar,.holding .deck,.holding .turn{opacity:0!important}
.bare .bar *,.bare .deck *,.bare .turn,.holding .bar *,.holding .deck *{pointer-events:none!important}
.turn{position:absolute;top:50%;left:18px;margin-top:-26px;width:52px;height:52px;opacity:0;transition:opacity .2s;pointer-events:none}
.turn.n{left:auto;right:18px}.turn i{width:52px;height:52px;border-radius:50%;background:rgba(0,0,0,.72);display:grid;place-items:center}
@media (hover:hover){#view:not(.bare):not(.near) .turn{opacity:.86;pointer-events:auto}}
.ask{color:var(--bad)!important}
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
@media (max-width:820px){.mine{order:-1;margin:0 6px 0 0}:root{--row:170px;--gap:6px}.top{grid-template-columns:1fr auto;gap:14px 10px;padding-bottom:20px}.paste{grid-column:1/-1;order:3}.tile{border-radius:16px}.cap{font-size:14px;padding:40px 12px 10px}.day{font-size:20px}.turn{display:none}.deck{padding:24px 20px 16px}.keys{grid-template-columns:1fr;gap:12px}.keys .l{display:none}.keys .c{justify-content:center}.keys .acts{display:grid;grid-template-columns:repeat(3,1fr)}.act{min-width:0}.picture .keys .c,.file .keys .c{display:none}.broken .keys .c{display:none}#view.video:not(.bare):not(.full):not(.near) .stage{bottom:250px}.disc{width:min(82vw,calc(100dvh - 520px));margin-bottom:290px}.coming{--r:1.05!important;flex-basis:42%}.coming .where{font-size:17px;left:14px;right:14px;top:13px;-webkit-line-clamp:2}.rings{width:64px;height:64px;top:12px}.how{flex-wrap:nowrap;justify-content:flex-start;overflow-x:auto;scrollbar-width:none;padding-bottom:18px;mask-image:linear-gradient(90deg,transparent,#000 16px,#000 calc(100% - 28px),transparent)}.how span{white-space:nowrap;padding:10px 14px}.empty h1{font-size:28px}}
@media (hover:none){.tile .cap small{display:none}}
@media (prefers-reduced-motion:reduce){*,*::before,*::after,::view-transition-group(*){animation:none!important;transition:none!important}}
`;
