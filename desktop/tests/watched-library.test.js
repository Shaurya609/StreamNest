'use strict';
const {test}=require('node:test'),assert=require('node:assert/strict');
const fs=require('node:fs'),vm=require('node:vm');
test('Watched lists synced whole-title selections and suppresses cleared legacy entries',async()=>{
 let Provider;
 const App={
  currentview:'Watched',
  db:{getWatched:async()=>[{movie_id:'tt2',type:'movie'}]},
  Providers:{install:provider=>{Provider=provider;}}
 };
 const selections={
  tt1:{whole:true,watched:true,title:{imdb:'tt1',kind:'shows',title:'Synced series'}},
  tt2:{whole:true,watched:false,title:{imdb:'tt2',kind:'movies',title:'Cleared movie'}}
 };
 const mods={
  i18n:{},
  './butter-provider/streamnest-sync':{beforeSelection:async()=>{}},
  './butter-provider/streamnest-manual-watched':{records:()=>selections},
  './butter-provider/streamnest-api':{movie:(title,show)=>({
    imdb_id:title.imdb,title:title.title,type:show?'show':'movie',genres:[]
  })}
 };
 const source=fs.readFileSync(require.resolve('../overlay/lib/providers/favorites.js'),'utf8');
 vm.runInNewContext(source,{window:{App},require:key=>mods[key]});
 const result=await new Provider().fetch({page:1,type:'All'});
 assert.equal(result.length,1);
 assert.equal(result[0].imdb_id,'tt1');
});
