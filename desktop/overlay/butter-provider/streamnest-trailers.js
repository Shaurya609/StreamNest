 'use strict';
const cache=new Map(),pending=new Map();
function videoId(value){if(typeof value!=='string')return '';if(/^[A-Za-z0-9_-]{11}$/.test(value))return value;try{const u=new URL(value);if(u.protocol!=='https:'||u.username||u.password)return '';const host=u.hostname.toLowerCase();let id='';if(host==='youtu.be')id=u.pathname.slice(1);else if(['youtube.com','www.youtube.com','m.youtube.com'].includes(host))id=u.pathname==='/watch'?u.searchParams.get('v'):(u.pathname.match(/^\/(?:embed|shorts)\/([^/]+)$/)||[])[1];return /^[A-Za-z0-9_-]{11}$/.test(id||'')?id:'';}catch(e){return '';}}
const url=value=>{const id=videoId(value);return id?'https://www.youtube.com/watch?v='+id:'';};
function candidates(meta,id){if(!meta||!/^tt\d+$/.test(id)||(meta.imdb_id||meta.id)!==id)return [];const ids=[];for(const t of (Array.isArray(meta.trailers)?meta.trailers:[]))if(t&&String(t.type).toLowerCase()==='trailer'){const v=videoId(t.source);if(v&&!ids.includes(v))ids.push(v);}for(const t of (Array.isArray(meta.trailerStreams)?meta.trailerStreams:[])){const v=videoId(t&&t.ytId);if(v&&!ids.includes(v))ids.push(v);}return ids.slice(0,4);}
async function resolve(title,fetch=require('./streamnest-net'),now=Date.now()){
 const id=title.imdb_id||title.imdb||'',kind=title.kind==='movies'||title.type==='movie'?'movie':'series';if(!/^tt\d+$/.test(id))return null;const key=kind+':'+id,old=cache.get(key);if(old&&now<old.expires)return old.value;if(pending.has(key))return pending.get(key);
 const job=(async()=>{const deadline=Date.now()+10000;const doc=await fetch('https://v3-cinemeta.strem.io/meta/'+kind+'/'+id+'.json',deadline),ids=candidates(doc.meta,id);let value=null,failed=false;for(const yt of ids.slice(0,3)){if(Date.now()>=deadline)break;try{const data=await fetch('https://www.youtube.com/oembed?url='+encodeURIComponent(url(yt))+'&format=json',deadline);if(data&&data.provider_name==='YouTube'&&typeof data.title==='string'&&data.title.trim()){value={id:yt,url:url(yt),title:data.title.slice(0,200),author:String(data.author_name||'').slice(0,120)};break;}}catch(e){failed=true;}}if(!failed||value){cache.set(key,{value,expires:now+(value?86400000:1800000)});while(cache.size>128)cache.delete(cache.keys().next().value);}return value;})();pending.set(key,job);try{return await job;}finally{pending.delete(key);}
}
function open(value,opener=link=>nw.Shell.openExternal(link)){const link=url(value);if(!link)throw Error('Trailer unavailable');opener(link);}
function play(value,doc){
 const id=videoId(value);if(!id)throw Error('Trailer unavailable');
 const previous=doc.getElementById('streamnest-trailer-dialog');
 if(previous){if(previous.open)previous.close();previous.remove();}
 const dialog=doc.createElement('dialog');
 dialog.id='streamnest-trailer-dialog';
 dialog.setAttribute('aria-label','YouTube trailer');
 dialog.style.cssText='position:fixed;inset:0;width:100%;height:100%;max-width:none;max-height:none;box-sizing:border-box;margin:0;border:0;padding:0;background:#000;color:white;display:flex;flex-direction:column;overflow:hidden';
 const controls=doc.createElement('div');
 controls.style.cssText='display:flex;align-items:center;gap:12px;padding:8px 16px;flex:none;font:15px sans-serif';
 const heading=doc.createElement('span');heading.textContent='Trailer';heading.style.flex='1';
 controls.appendChild(heading);
 for(const [label,action] of [['Close trailer',()=>dialog.close()],['Open in YouTube',()=>{dialog.close();module.exports.open(id);}]]){
  const button=doc.createElement('button');button.type='button';button.textContent=label;button.style.cssText='font:inherit;color:inherit;background:#20242b;border:1px solid #646973;border-radius:4px;padding:7px 12px;cursor:pointer';button.addEventListener('click',action);controls.appendChild(button);
 }
 dialog.appendChild(controls);
 const player=doc.createElement('webview');
 const embed='https://www.youtube.com/embed/'+id+'?playsinline=1';
 player.setAttribute('partition','streamnest-trailers');
 player.setAttribute('aria-label','YouTube trailer player');
 player.style.cssText='display:flex;flex:1;width:100%;min-height:0;background:black';
 dialog.appendChild(player);doc.body.appendChild(dialog);
 const opener=doc.activeElement;
 dialog.addEventListener('close',()=>{dialog.remove();if(opener?.isConnected)opener.focus();},{once:true});
 dialog.showModal();
 player.addEventListener('newwindow',event=>event.preventDefault());
 player.addEventListener('loadabort',event=>{
  if(!event.isTopLevel||event.code===-3||!player.isConnected)return;
  const message=doc.createElement('p');message.textContent='Embedded playback is unavailable. Open the trailer in YouTube.';
  player.replaceWith(message);
 });
 try{
  player.request.onBeforeSendHeaders.addListener(details=>({
   requestHeaders:details.requestHeaders.filter(header=>header.name.toLowerCase()!=='referer')
    .concat({name:'Referer',value:'https://streamnest/'})
  }),{urls:['https://www.youtube.com/embed/*'],types:['main_frame']},['blocking','requestHeaders','extraHeaders']);
 }catch(error){/* The external player remains available on unsupported runtimes. */}
 player.setAttribute('src',embed);
 return dialog;
}
function attach(view,button){const version=view._trailerGeneration=(view._trailerGeneration||0)+1;button.hide().attr({role:'button',tabindex:0,'aria-label':'Play trailer'});button.off('.snTrailer').on('focus.snTrailer',()=>button.css({outline:'2px solid #99c5ff',outlineOffset:'2px'})).on('blur.snTrailer',()=>button.css({outline:'',outlineOffset:''}));module.exports.resolve(view.model.attributes).then(result=>{if(view.isDestroyed()||version!==view._trailerGeneration||!result)return;view._streamnestTrailer=result.url;button.empty().append('<i class="fa fa-play" aria-hidden="true"></i>').append(' Trailer').attr('title','Play trailer').show();button.on('click.snTrailer',event=>{event.preventDefault();event.stopImmediatePropagation();if(!button.prop('disabled')&&!button.hasClass('disabled'))module.exports.play(result.url,button[0].ownerDocument);});button.on('keydown.snTrailer',e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();e.stopImmediatePropagation();button.trigger('click');}}).on('keyup.snTrailer',e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();e.stopImmediatePropagation();}});}).catch(()=>{});}
module.exports={videoId,url,candidates,resolve,open,play,attach,clear(){cache.clear();pending.clear();}};
