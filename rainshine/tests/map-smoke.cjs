// Lightweight interaction test for the bundled picker, without network or a browser.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const html = fs.readFileSync('app/src/main/assets/rainshine-map.html','utf8');
const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(m=>m[1]);
assert.equal(scripts.length, 2);
new Function(scripts[0]); // bundled Leaflet parses
const source = scripts[1]
    .replace('__RAINSHINE_LAT__','37.6').replace('__RAINSHINE_LON__','-122.4')
    .replace('__RAINSHINE_HAS_INITIAL__','true');
const elements = Object.fromEntries(['layers','point','elevation','pick','tileError','cancel'].map(id=>[id,{style:{},disabled:id==='pick'}]));
let click, tile, latlon, pending=[];
const map = {
    setView(){return this}, hasLayer(l){return l===tile}, removeLayer(){tile=null},
    on(event,cb){assert.equal(event,'click');click=cb}
};
const L = {
    map:()=>map,
    tileLayer:(url)=>({url,on(){return this},addTo(){tile=this;return this}}),
    circleMarker:(arr)=>({addTo(){latlon=arr;return this},setLatLng(a){latlon=a}})
};
const location={href:''};
const fetch=(url)=>{pending.push(url);return Promise.resolve({ok:true,json:()=>Promise.resolve({elevation:[1500]})})};
const savedLayer = {};
const storage = {getItem:key=>savedLayer[key]??null,setItem:(key,value)=>{savedLayer[key]=value}};
const execute = new Function('L','document','location','fetch','AbortController','localStorage',source);
execute(L,{getElementById:id=>elements[id]},location,fetch,AbortController,storage);
assert.equal(pending.length,0,'No elevation request before selecting a point');
assert.match(tile.url,/openstreetmap/);
elements.layers.onclick();assert.match(tile.url,/USGSTopo/);
assert.equal(savedLayer['rainshine.map.layer'],'topo');
execute(L,{getElementById:id=>elements[id]},location,fetch,AbortController,storage);
assert.match(tile.url,/USGSTopo/,'Map style is remembered');
click({latlng:{lat:37.75432,lng:-119.59321}});
assert.equal(elements.pick.disabled,false);
assert.equal(pending.length,1);
assert.match(pending[0],/latitude=37.754320/);
assert.equal(latlon[0],37.75432);
elements.pick.onclick();
assert.equal(location.href,'rainshine://select?latitude=37.754320&longitude=-119.593210');
click({latlng:{lat:40,lng:240}});
assert.equal(latlon[1],-120,'Wrap longitude');
elements.pick.onclick();
assert.equal(location.href,'rainshine://select?latitude=40.000000&longitude=-120.000000');
elements.cancel.onclick();
assert.equal(location.href,'rainshine://cancel');
console.log('Map smoke test passed');
