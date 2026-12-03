 'use strict';
const fs=require('fs'),path=require('path'),C=require('./streamnest-sync-crypto');
const {metadata}=require('./streamnest-home-sync');
let adapter;

function merge(current,incoming){
  const rows=new Map();
  for(const state of [current,incoming]){
    for(const [id,row] of Object.entries(state||{})){
      if(!/^tt[0-9]+$/.test(id)||!row||typeof row.saved!=='boolean'
          ||!Number.isSafeInteger(row.updatedAt)||row.updatedAt<1||row.updatedAt>Date.now()+86400000)continue;
      const title=metadata(row.title||{});
      if(!title||title.imdb!==id)continue;
      const old=rows.get(id);
      if(!old||row.updatedAt>old.updatedAt||row.updatedAt===old.updatedAt&&!row.saved&&old.saved)
        rows.set(id,{saved:row.saved,updatedAt:row.updatedAt,title});
    }
  }
  return Object.fromEntries([...rows].sort(([a,x],[b,y])=>y.updatedAt-x.updatedAt||(a<b?-1:1)));
}

function install(App,db){
  if(adapter)return;
  const file=path.join(nw.App.dataPath,'streamnest-favorites-v1.json');
  const add=db.addBookmark.bind(db),remove=db.deleteBookmark.bind(db);
  let queue=Promise.resolve();
  function serial(action){
    const next=queue.then(action);
    queue=next.catch(()=>{});
    return next;
  }
  function read(){
    try{return JSON.parse(fs.readFileSync(file,'utf8'));}
    catch(e){if(e.code==='ENOENT')return {};throw e;}
  }
  function store(rows){
    fs.writeFileSync(file+'.tmp',JSON.stringify(rows),{mode:0o600});
    fs.renameSync(file+'.tmp',file);
  }
  async function titleFor(id,type){
    const raw=await (type==='movie'?db.getMovie(id):db.getTVShowByImdb(id));
    if(!raw)return null;
    const kind=type==='movie'?'movies':raw.animeSeries||raw.original_language==='ja'&&raw.genres?.includes('animation')?'animes':'shows';
    return metadata({...raw,imdb:id,kind,poster_big:raw.images?.poster||raw.poster_big});
  }
  async function collect(){
    const rows=read();
    for(const entry of await db.getAllBookmarks()){
      if(rows[entry.imdb_id])continue;
      const title=await titleFor(entry.imdb_id,entry.type);
      if(title)rows[entry.imdb_id]={saved:true,updatedAt:1,title};
    }
    return rows;
  }
  function update(id,title,saved){
    if(!title)return;
    const rows=read();
    rows[id]={title,saved,updatedAt:Math.max(Date.now(),(rows[id]?.updatedAt||0)+1)};
    store(rows);
    require('./streamnest-sync').request(true);
  }
  db.addBookmark=(id,type)=>serial(async()=>{
    const data=await add(id,type);
    update(id,await titleFor(id,type),true);
    return data;
  });
  db.deleteBookmark=(id)=>serial(async()=>{
    const current=await collect();
    const data=await remove(id);
    update(id,current[id]?.title,false);
    return data;
  });
  const flush=db.deleteBookmarks.bind(db);
  db.deleteBookmarks=()=>serial(async()=>{
    const rows=await collect();
    const data=await flush();
    for(const row of Object.values(rows)){
      row.saved=false;
      row.updatedAt=Math.max(Date.now(),row.updatedAt+1);
    }
    store(rows);
    require('./streamnest-sync').request(true);
    return data;
  });
  adapter={
    records:()=>serial(collect),
    apply:(incoming,stillConnected)=>serial(async()=>{
      if(!stillConnected())return;
      const next=merge(await collect(),incoming);
      if(!stillConnected())return;
      const present=new Set((await db.getAllBookmarks()).map(r=>r.imdb_id));
      let changed=false;
      for(const [id,row] of Object.entries(next)){
        if(!stillConnected())return;
        if(row.saved&&!present.has(id)){
          const movie=row.title.kind==='movies';
          const old=await (movie?db.getMovie(id):db.getTVShowByImdb(id));
          if(!old){
            const title=row.title;
            const data=require('./streamnest-api').movie(title,!movie,title.language==='hi');
            data.animeSeries=title.kind==='animes';
            data.original_language=data.animeSeries?'ja':title.language;
            await (movie?db.addMovie(data):db.addTVShow(data));
          }
          await add(id,movie?'movie':'show');
          changed=true;
        }else if(!row.saved&&present.has(id)){
          await remove(id);
          changed=true;
        }
      }
      store(next);
      if(changed&&App.currentview==='Favorites')App.vent.trigger('favorites:render');
    })
  };
  App.vent.on('favorites:list',()=>require('./streamnest-sync').request(true));
  const timer=setInterval(()=>{if(App.currentview==='Favorites')require('./streamnest-sync').request();},60000);
  timer.unref?.();
}

async function sync(code,call,current){
  if(!adapter)return;
  const derived=C.favoritesCode(code),stillConnected=()=>current()===code;
  for(let attempt=0;attempt<3;attempt++){
    if(!stillConnected())return;
    const remote=await call(derived);
    if(!stillConnected())return;
    const incoming=remote.payload?C.openDocument(derived,remote.payload):{};
    const next=merge(await adapter.records(),incoming);
    if(!stillConnected()||!Object.keys(next).length)return;
    if(JSON.stringify(next)===JSON.stringify(merge({},incoming))){await adapter.apply(next,stillConnected);return;}
    if(Buffer.byteLength(JSON.stringify(next))>90000)throw Error('Favorites are too large to sync');
    const reply=await call(derived,C.seal(derived,next),remote.revision);
    if(!stillConnected())return;
    if(!reply.conflict){await adapter.apply(next,stillConnected);return;}
  }
  throw Error('Favorites changed during sync');
}
module.exports={merge,install,sync};
