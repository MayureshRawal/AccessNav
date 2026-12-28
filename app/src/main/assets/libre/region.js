'use strict';
let page = 0;
const box = document.getElementById('box'), grip = document.getElementById('grip');
let map, selection, custom, loaded = false;
const geo = (type, coordinates) => ({type:'Feature', properties:{}, geometry:{type,coordinates}});
function drawRegion(r) {
    const [w,s,e,n] = r.bounds;
    if (r.mode === 'ROUTE') return geo('LineString',r.points);
    if (r.mode === 'CUSTOM') return geo('Polygon',[[[w,s],[e,s],[e,n],[w,n],[w,s]]]);
    const [x,y] = r.points[0], ring=[];
    for (let i=0;i<96;i++) {
        const a = i*Math.PI/48;
        ring.push([x+Math.cos(a)*(e-w)/2,y+Math.sin(a)*(n-s)/2]);
    }
    return geo('Polygon',[[...ring,ring[0]]]);
}
function fit(regions) {
    if (!regions.length) return;
    const bounds = new maplibregl.LngLatBounds();
    for (const r of regions) {
        const [w,s,e,n] = r.bounds;
        bounds.extend([w,s]); bounds.extend([e,n]);
    }
    map.fitBounds(bounds, {duration:0,padding:32,maxZoom:16});
}
function report() {
    if (!loaded || !selection || selection.mode === 'ROUTE') return;
    const b=box.getBoundingClientRect(), a=map.unproject([b.left,b.bottom]), c=map.unproject([b.right,b.top]);
    const center=map.getCenter();
    Bridge.position(page, selection.mode,center.lat,center.lng,a.lat,a.lng,c.lat,c.lng);
}
grip.onpointerdown = e => grip.setPointerCapture(e.pointerId);
grip.onpointermove = e => {
    if (!grip.hasPointerCapture(e.pointerId)) return;
    const w=Math.min(42,Math.max(6,100-e.clientX*100/innerWidth));
    const h=Math.min(42,Math.max(10,100-e.clientY*100/innerHeight));
    box.style.inset=h+'% '+w+'%';
};
grip.onpointerup=report;
function select(r,reset) {
    selection=r;
    custom=r.mode==='CUSTOM';
    box.style.display=custom?'block':'none';
    if (reset && !custom) fit([r]);
    if (reset && custom) report();
    map.getSource('areas').setData({type:'FeatureCollection',features:custom?[]:[drawRegion(r)]});
    map.getSource('center').setData({type:'FeatureCollection',features:r.mode==='RADIUS'?[geo('Point',r.points[0])]:[]});
    map.setPaintProperty('corridor','line-width',widthFor(r));
}
function widthFor(r) {
    const pixels = r.km*2000/(78271.52*Math.cos(r.points[0][1]*Math.PI/180));
    return ['interpolate',['exponential',2],['zoom'],0,pixels,20,pixels*1048576];
}
function start(config) {
    page = config.page;
    const light=config.light;
    const empty={type:'FeatureCollection',features:[]};
    const message = document.getElementById('msg');
    message.textContent = config.online ? 'Loading streets…' : config.saved ? 'Downloaded streets' : 'Offline · No saved streets';
    const text=light?'#273653':'#f1f5ff', bg=light?'#e4e8eb':'#1b2534';
    const base=(id,layer,type,paint,extra={})=>({id,type,source:'base','source-layer':layer,paint,...extra});
    const label=(id,layer,minzoom,line)=>base(id,layer,'symbol',{'text-color':text,'text-halo-color':bg,'text-halo-width':1.5},{
        minzoom,layout:{'symbol-placement':line?'line':'point','text-field':['coalesce',['get','name:en'],['get','name'],''],
            'text-font':['Noto Sans Regular'],'text-size':line?11:12,'text-padding':6}});
    const layers=[
        {id:'background',type:'background',paint:{'background-color':bg}},
        base('park','park','fill',{'fill-color':light?'#bfdcc9':'#1c433d'}),
        base('water','water','fill',{'fill-color':light?'#9bcbe8':'#194562'}),
        base('blocks','building','fill',{'fill-color':light?'#cbd2dc':'#334154'},{minzoom:13}),
        base('roads','transportation','line',{'line-color':light?'#fff':'#60738b','line-width':['interpolate',['exponential',1.5],['zoom'],6,0.45,14,3,19,24]}),
        base('main','transportation','line',{'line-color':light?'#ffcf85':'#b9c4d9','line-width':['interpolate',['exponential',1.5],['zoom'],6,1,14,5,19,35]},
            {filter:['in','class','motorway','trunk','primary','secondary']}),
        base('bridges','transportation','line',{'line-color':light?'#b3b6ef':'#abbafa','line-width':['interpolate',['linear'],['zoom'],10,1,15,5,19,18]},
            {filter:['==','brunnel','bridge']}),
        label('cities','place',6,false),label('streets','transportation_name',12,true),label('places','poi',15,false)
    ];
    const lineFilter=['==','$type','LineString'];
    layers.push({id:'shade',type:'fill',source:'areas',filter:['==','$type','Polygon'],paint:{'fill-color':'#99afff','fill-opacity':0.17}},
        {id:'edge',type:'line',source:'areas',filter:['==','$type','Polygon'],paint:{'line-color':'#b9c8ff','line-width':2,'line-dasharray':[3,2]}},
        {id:'corridor',type:'line',source:'areas',filter:lineFilter,layout:{'line-join':'round','line-cap':'round'},paint:{'line-color':'#97b7ff','line-opacity':0.22,'line-width':12}},
        {id:'axis',type:'line',source:'areas',filter:lineFilter,paint:{'line-color':'#a2b3ff','line-width':3}},
        {id:'dot',type:'circle',source:'center',paint:{'circle-radius':6,'circle-color':'#5588ff','circle-stroke-width':2,'circle-stroke-color':'#fff'}});
    const sources={base: config.online
        ? {type:'vector',url:'https://tiles.openfreemap.org/planet'}
        : {type:'vector',tiles:['https://offline.local/tile/{z}/{x}/{y}'],maxzoom:14}};
    for(const key of ['areas','center']) sources[key]={type:'geojson',data:empty};
    try {
        map=new maplibregl.Map({container:'map',center:config.center,zoom:12,maxZoom:20,renderWorldCopies:false,
            pitch:0,attributionControl:false,style:{version:8,sources,layers,
                glyphs:config.online?'https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf':'https://offline.local/font/{fontstack}/{range}'}});
        map.addControl(new maplibregl.NavigationControl({showCompass:false}));
        map.dragRotate.disable(); map.touchZoomRotate.disableRotation(); map.touchPitch.disable();
        map.on('moveend',report);
        map.on('click',e=>{if (!selection || selection.mode!=='ROUTE') map.jumpTo({center:e.lngLat});});
    } catch (error) {
        message.textContent = 'Map preview could not start';
        return;
    }
    map.on('error', e => {
        if (!config.online) return;
        if (config.saved && map.getSource('base')?.setTiles) {
            map.getSource('base').setTiles(['https://offline.local/tile/{z}/{x}/{y}']);
            config.online = false;
            message.textContent = 'Showing downloaded streets';
        } else {
            message.textContent = 'Streets unavailable · Check connection';
        }
    });
    map.on('sourcedata', e => {
        if (config.online && e.sourceId === 'base' && e.tile && e.isSourceLoaded) message.textContent = '';
    });
    map.once('style.load',()=>{ loaded=true; Bridge.ready(page); });
}
