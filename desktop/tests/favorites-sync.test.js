'use strict';
const {test}=require('node:test'),assert=require('node:assert/strict');
const fs=require('node:fs'),path=require('node:path'),os=require('node:os');
const F=require('../overlay/butter-provider/streamnest-favorites');
const C=require('../overlay/butter-provider/streamnest-sync-crypto');
const code='0000-0000-0000-0000-0000-0000-0000-0000-3747';
const derived='F314-017F-5352-0AE0-2307-204C-2480-F5B1-4E0A';
const title=(imdb,kind='shows')=>({imdb,kind,title:'Example '+imdb,genres:[]});
const row=(imdb,saved,updatedAt,kind)=>({saved,updatedAt,title:title(imdb,kind)});
test('Favorites encryption namespace matches Android and is separate from progress',()=>{
 assert.equal(C.favoritesCode(code),derived);
 const value={tt1:row('tt1',true,1)},sealed=C.seal(derived,value);
 assert.deepEqual(C.openDocument(derived,sealed),value);
 assert.throws(()=>C.openDocument(code,sealed));
});
test('Favorites prefer removals on ties and permit a later re-add',()=>{
 const active={tt1:row('tt1',true,10)},removed={tt1:row('tt1',false,10)};
 assert.equal(F.merge(active,removed).tt1.saved,false);
 assert.equal(F.merge(removed,active).tt1.saved,false);
 assert.equal(F.merge(removed,{tt1:row('tt1',true,11)}).tt1.saved,true);
 assert.deepEqual(F.merge({tt2:row('tt1',true,1)},{}),{});
});
test('desktop imports legacy Favorites and exchanges additions and removals through encrypted sync',async()=>{
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),'streamnest-favorites-'));
 global.nw={App:{dataPath:dir}};
 const saved=new Map([['tt1','show']]);
 const library=new Map([['tt1',{...title('tt1'),imdb_id:'tt1'}]]);
 const db={
  getAllBookmarks:async()=>[...saved].map(([imdb_id,type])=>({imdb_id,type})),
  getMovie:async id=>library.get(id),getTVShowByImdb:async id=>library.get(id),
  addMovie:async t=>library.set(t.imdb_id,t),addTVShow:async t=>library.set(t.imdb_id,t),
  addBookmark:async(id,type)=>saved.set(id,type),deleteBookmark:async id=>saved.delete(id),
  deleteBookmarks:async()=>saved.clear()
 };
 let remote={tt2:row('tt2',true,4,'movies')},revision=1,rendered=0;
 const call=async(namespace,payload,expected)=>{
  assert.equal(namespace,derived);
  if(!payload)return {revision,payload:C.seal(derived,remote)};
  assert.equal(expected,revision);
  remote=C.openDocument(derived,payload);revision++;
  return {revision};
 };
 try{
  F.install({currentview:'Favorites',vent:{on(){},trigger(){rendered++;}}},db);
  await F.sync(code,call,()=>code);
  assert.equal(remote.tt1.saved,true);
  assert.equal(saved.has('tt2'),true);
  assert.equal(rendered,1);
  remote.tt1=row('tt1',false,20);
  await F.sync(code,call,()=>code);
  assert.equal(saved.has('tt1'),false);
  await db.deleteBookmark('tt2');
  await F.sync(code,call,()=>code);
  assert.equal(remote.tt2.saved,false);
  await db.addBookmark('tt2','movie');
  await F.sync(code,call,()=>code);
  assert.equal(remote.tt2.saved,true);
 }finally{
  delete global.nw;
  for(const file of fs.readdirSync(dir))fs.unlinkSync(path.join(dir,file));
  fs.rmdirSync(dir);
 }
});
