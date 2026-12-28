/* Coverage is optional. One geographic shape per package, independent of tile boundaries. */
function installCoverage(map, regions) {
    const features=[];
    const line = (id,type,paint,filter,layout={})=>map.addLayer({id,type,source:'coverage',paint,filter,layout});
    regions.forEach((r,i)=>{
        const [w,s,e,n]=r.bounds;
        const add=(type,coordinates)=>features.push({type:'Feature',properties:{i,name:r.name+(r.partial?' · Partial':''),color:r.partial?'#fbbf24':'#5eead4'},geometry:{type,coordinates}});
        if(r.mode==='ROUTE') add('LineString',r.points);
        else if(r.mode==='CUSTOM') add('Polygon',[[[w,s],[e,s],[e,n],[w,n],[w,s]]]);
        else {
            const ring=[];
            for(let k=0;k<96;k++){
                const a=k*Math.PI/48;
                ring.push([(e+w+(e-w)*Math.cos(a))/2,(s+n+(n-s)*Math.sin(a))/2]);
            }
            add('Polygon',[[...ring,ring[0]]]);
        }
        add('Point',r.points[Math.floor(r.points.length/2)] && r.mode==='ROUTE' ?
            r.points[Math.floor(r.points.length/2)] : [(w+e)/2,(n+s)/2]);
    });
    map.addSource('coverage',{type:'geojson',data:{type:'FeatureCollection',features}});
    line('areas','fill',{'fill-color':['get','color'],'fill-opacity':0.15,'fill-outline-color':['get','color']},['==','$type','Polygon']);
    regions.forEach((r,i)=>{
        if(r.mode!=='ROUTE') return;
        const px=r.km*2000/(78271.52*Math.cos(r.points[0][1]*Math.PI/180));
        line('buffer'+i,'line',{'line-width':['interpolate',['exponential',2],['zoom'],0,px,20,px*1048576],
            'line-color':['get','color'],'line-opacity':0.18},['all',['==','$type','LineString'],['==','i',i]],
            {'line-cap':'round','line-join':'round'});
    });
    line('areaNames','symbol',{'text-color':'#ffffff','text-halo-color':'#101820','text-halo-width':2},['==','$type','Point'],
        {'text-field':'{name}','text-size':13,'text-font':['Noto Sans Regular']});
}
