"use strict";
const $ = s => document.querySelector(s);
const all = s => [...document.querySelectorAll(s)];
const styles = ["并排对比","晴川","纸笺","奶油"];
const notes = ["","通栏山景 · 柔和留白","纸感排版 · 紧凑明细","圆润分组 · 彩色图标"];
const wide = matchMedia("(min-width: 901px)");
const digits = n => String(n).padStart(2,"0");
const today = "2026-12-29";
const current = today.slice(0,7);
const categories = [Object.keys(paths).slice(0,34),["工资","兼职","理财","礼金","其他"]];
const samples = [
    [29,"餐饮","燕麦拿铁",1850],[29,"交通","地铁",450],[29,"购物","帆布手提袋",8900],
    [28,"兼职","设计稿酬",60000,1],[28,"餐饮","番茄牛腩饭",2680],[28,"书籍","山茶文具店",3280],
    [27,"水果","砂糖橘",1650],[27,"娱乐","周末电影",4500],[26,"餐饮","朋友聚餐",18600],
    [25,"购物","羊毛围巾",16800],[24,"交通","高铁票",23150],[23,"餐饮","燕麦拿铁",1850],
    [22,"日用","洗衣液",2990],[21,"餐饮","寿喜锅",10800],[19,"交通","地铁",400],
    [18,"餐饮","番茄牛腩饭",2680],[16,"娱乐","音乐会",28000],[15,"书籍","设计心理学",5690],
    [14,"餐饮","早午餐",7300],[13,"购物","台灯",13900],[11,"餐饮","火锅",17600],
    [10,"工资","十二月工资",520000,1],[8,"交通","高铁票",23150],[7,"运动","游泳月卡",20000],
    [5,"餐饮","日式定食",5200],[4,"日用","超市采购",10865],[3,"餐饮","烤肉",13500],
    [2,"购物","运动鞋",36900],[1,"餐饮","燕麦拿铁",1850]
];
function seed(){
    return [12,11,10].flatMap(m=>samples.filter((_,i)=>m===12||i%m!==0)
        .map(([d,cat,name,fen,inc],i)=>({date:'2026-'+m+'-'+digits(d),cat,
            name:cat==="工资"?m+"月工资":name,fen:Math.round(fen*m/12),inc:inc||0,id:m*100-i})));
}
let data=seed(),serial=1300,view=+document.body.dataset.start,night=false;
let page="ledger",month=current,chart=0,selected="",day=0,sheet="",year=2026;
let prev="",origin="",draft={},panel=false,filter={},pending={},positions={},timer;
const extra={
    giftOut:"M3 9h18v11H3ZM3 10l9 6 9-6M12 9V2M9 5l3-3 3 3",
    moon:"M20.5 14A9 9 0 0 1 10 3a9 9 0 1 0 10.5 11Z",
    sun:"M7 12a5 5 0 1 0 10 0a5 5 0 1 0-10 0M12 2v2M12 20v2M2 12h2M20 12h2M5 5l1 1M18 18l1 1M5 19l1-1M18 6l1-1",
    reset:"M3 5v6h6M3 11a9 9 0 1 1 2 7",
    expand:"M14 4h6v6M20 4l-6 6M4 14v6h6M4 20l6-6",
    close:"M6 6l12 12M6 18L18 6",more:"M4 12h.5M12 12h.5M20 12h.5",
    grid:"M3 3h7v7H3ZM14 3h7v7h-7ZM3 14h7v7H3ZM14 14h7v7h-7Z",
    out:"M12 16V3M7 8l5-5 5 5M4 14v6h16v-6",
    into:"M12 3v13M7 11l5 5 5-5M4 14v6h16v-6",
    bolt:"M14 2L4 14h7l-1 8 10-13h-7Z",
    shield:"M12 2L3 6v6q1 6 9 10 8-4 9-10V6ZM8 12l3 3 5-6"
};
function icon(k,size=22){
    return `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="${k==='more'?3.5:1.75}" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><path d="${paths[k]||extra[k]}"/></svg>`;
}
const esc = s=>String(s??"").replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;');
const money = f=>(f<0?"−":"")+ (Math.abs(f)/100).toLocaleString("en-US",{maximumFractionDigits:2});
const total = (arr,inc=0)=>arr.reduce((s,x)=>s+(x.inc===inc?x.fen:0),0);
const btn=(act,label,cls="",attrs="")=>`<button data-act="${act}" class="${cls}" ${attrs}>${label}</button>`;
const ib=(act,k,label)=>btn(act,icon(k),"iconBtn",`aria-label="${label}" title="${label}"`);
const on=x=>x?"selected":"";
const disabled=x=>x?"disabled":"";
const md=date=>+date.slice(5,7)+"月"+ +date.slice(-2)+"日";
const ym=m=>m.slice(0,4)+"年"+ +m.slice(-2)+"月";
const last=m=>m===current?29:new Date(+m.slice(0,4),+m.slice(5),0).getDate();
const monthRows=()=>data.filter(x=>x.date.startsWith(month));
const shade=[["#ffe8c3","#965417"],["#e0ebf3","#3b6175"],["#f9ddd1","#924938"],["#dfefe1","#386849"],["#eee6d7","#735b38"],["#f5e5cd","#795128"]];
function badge(cat,inc=0,size=22){
    const i=["餐饮","交通","购物","工资","书籍","日用"].indexOf(cat);
    const [bg,ink]=shade[inc?3:i>=0?i:categories[0].indexOf(cat)%6];
    return `<span class="badge" style="--pastel:${bg};--tone:${ink}">${icon(!inc&&cat==="礼金"?"giftOut":cat,size)}</span>`;
}
function toast(t){
    clearTimeout(timer);$("#notice").textContent=t;
    timer=setTimeout(()=>$("#notice").textContent="",2000);
}
function tools(v){
    $("#tools").innerHTML=`<div class="brand">${logo}记账星<span>暖极简预览</span></div>
    <div class="tabs">${styles.map((s,i)=>btn('view:'+i,(i?"ABC"[i-1]+"  ":"")+s,i===v?'current':'')).join('')}</div>
    <div class="actions">${btn('night',icon(night?'sun':'moon',18)+'<span>'+(night?'浅色':'深色')+'</span>','','aria-label="切换明暗"')}
    ${btn('reset',icon('reset',18)+'<span>重置</span>','','aria-label="重置预览"')}</div>`;
}
function nav(){
    return "<nav>"+["ledger","chart","entry","search","settings"].map((x,i)=>{
        let name=["账本","图表","记一笔","搜索","设置"][i];
        return btn('goto:'+x,i===2?icon("plus",30):icon(x,23)+name,i===2?"add":page===x?"active":"","aria-label="+name);
    }).join("")+"</nav>";
}
function monthBar(){
    return '<div class="month">'+btn('picker',ym(month)+icon('dropdown',19))+(month!==current?btn('month:'+current,'回到本月'):'')+'</div>';
}
function metrics(labels,values){
    return '<div class="metric">'+labels.map((s,i)=>`<div><span class="label">${s}</span><b>${money(values[i])}</b></div>`).join('')+'</div>';
}
function rows(arr){
    let groups=new Map();
    for(let x of arr)if(groups.has(x.date))groups.get(x.date).push(x);else groups.set(x.date,[x]);
    return [...groups].sort(([a],[b])=>b.localeCompare(a)).map(([date,list])=>{
        let name=date===today?"今天":date==="2026-12-28"?"昨天":"周"+"日一二三四五六"[new Date(date+"T12:00").getDay()];
        return `<div class="group"><div class="day"><div class="groupname"><strong>${name}</strong>${date.slice(0,4)==="2026"?"":date.slice(0,4)+"年"}${md(date)}</div>
        <span>${total(list)?"支出 "+money(total(list)):""} ${total(list,1)?" 收入 "+money(total(list,1)):""}</span></div><div class="rows">${list.map(x=>btn('edit:'+x.id,
        badge(x.cat,x.inc)+'<span class="itemName"><span>'+esc(x.name)+'</span><small>'+x.cat+'</small></span><b class="amount">'+(x.inc?'+':'−')+money(x.fen)+'</b>',"row "+(x.inc?"income":""))).join("")}</div></div>`;
    }).join("");
}
const empty=(msg,action="")=>'<div class="empty">'+icon("ledger",36)+msg+action+'</div>';
function ledger(i){
    let arr=monthRows(),cost=total(arr),income=total(arr,1);
    return monthBar()+`<div class="scroll"><div class="summary">${[mountain,branch,kitten][i-1]}
    <div class="label">本月支出（元）</div><div class="big">${money(cost)}</div>
    ${metrics(["收入","收支差额"],[income,income-cost])}</div>${rows(arr)||empty('本月还没有账目，点「＋」记一笔')}</div>`;
}
function seg(labels,active,act){
    return '<div class="seg">'+labels.map((s,i)=>btn(act+':'+i,s,on(active===i))).join("")+'</div>';
}
const palette=["#ffbf32","#cf7a4c","#80a68a","#9a7651","#e7a79b","#7c9ba5","#aaa497"];
function shares(arr){
    const sum=total(arr),cats=[...new Set(arr.map(x=>x.cat))].map(c=>[c,total(arr.filter(x=>x.cat===c))]).sort((a,b)=>b[1]-a[1]);
    let parts=cats.slice(0,6);
    if(cats.length>6)parts.push(["其余类别",sum-parts.reduce((s,x)=>s+x[1],0)]);
    const pct=n=>(n*100/sum).toFixed(1)+"%";
    let offset=0,focus=parts.find(x=>x[0]===selected);
    return `<div class="box"><div class="ring"><svg viewBox="0 0 200 200">${parts.map(([c,n],i)=>{
        let len=n/sum*100,arc=`<circle data-act="pick:${c}" cx="100" cy="100" r="82" pathLength="100" stroke="${palette[i]}" fill="none" stroke-width="${c===selected?34:25}" stroke-dasharray="${Math.max(.02,len-.4)} 100" stroke-dashoffset="-${offset}"/>`;
        offset+=len;return arc;
    }).join("")}</svg>${btn("pick:",focus?`<small>${selected}</small>${money(focus[1])}<small>${pct(focus[1])}</small>`:`<small>本月支出</small>${money(sum)}<small>共 ${arr.length} 笔</small>`)}</div>
    <div class="legend">${parts.map(([c,n],i)=>btn('pick:'+c,`<i style="background:${palette[i]}"></i>${c}<span>${pct(n)}</span>`,c===selected?'hit':'')).join("")}</div></div>
    <h3>支出排行</h3>${cats.map(([c,n],i)=>btn('rank:'+c,badge(c)+'<span class="itemName">'+c+'<small>'+pct(n)+'</small></span><b class="amount">'+money(n)+'</b>'+icon("chevron_right",16),'row '+((selected===c||selected==="其余类别"&&i>5)?"hit":""))).join("")}`;
}
let trendData;
function trend(arr){
    let days=Array.from({length:last(month)},(_,i)=>arr.filter(x=>+x.date.slice(-2)===i+1)),amounts=days.map(x=>total(x));
    if(!day)day=amounts.findLastIndex(Boolean)+1;
    const max=Math.max(...amounts),points=amounts.map((n,i)=>[i*300/Math.max(1,days.length-1),127-n*115/max]);
    const line=points.map(x=>x.join(",")).join(" "),cost=total(arr);
    trendData={days,amounts,points};
    return `<div class="box" style="padding-block:18px">${metrics(["本月支出（元）","日均支出"],[cost,Math.round(cost/days.length)])}
    <svg class="trend" viewBox="0 0 300 135" aria-label="选择日期">
    <path d="M0 12H300M0 70H300M0 127H300" stroke="var(--line)" stroke-dasharray="3 3"/>
    <polygon points="0,127 ${line} 300,127" fill="var(--gold)" opacity=".15"/>
    <polyline points="${line}" stroke="var(--gold)" stroke-width="2.5" stroke-linejoin="round" fill="none"/>
    <path d="M${points[day-1][0]} 0v127" stroke="var(--brown)" stroke-dasharray="3 4"/>
    <circle cx="${points[day-1][0]}" cy="${points[day-1][1]}" r="5" fill="var(--gold)" stroke="var(--ink)"/></svg>
    <small class="split"><span>1日</span><span>${Math.ceil(days.length/2)}日</span>${days.length}日</small>
    <h3 class="split">${day}日 · ${days[day-1].length} 笔 <span>¥ ${money(amounts[day-1])}</span></h3>
    <div class="split">${btn("day:-1","前一天","pill",disabled(day===1))}${btn("detail:"+day,"查看明细","primary",disabled(!amounts[day-1]))}${btn("day:1","后一天","pill",disabled(day===days.length))}</div></div>
    <h3>每日支出</h3>${amounts.map((n,i)=>n?btn("detail:"+(i+1),(i+1)+'日　<small>'+days[i].length+' 笔</small><b>'+money(n)+'</b>'+icon('chevron_right',16),'setting'):"").reverse().join("")}`;
}
function charts(){
    let a=monthRows().filter(x=>!x.inc);
    return monthBar()+seg(["类别占比","每日趋势"],chart,"chart")+'<div class="scroll pad">'+(a.length?(chart?trend(a):shares(a)):empty("这个月还没有支出"))+'</div>';
}
function matches(){
    let f=filter;
    let arr=data.filter(x=>!x.inc&&x.name.toLowerCase().includes(f.q.trim().toLowerCase())&&
        (!f.cats.length||f.cats.includes(x.cat))&&(!f.from||x.date>=f.from)&&(!f.to||x.date<=f.to));
    const d=f.from||f.to;
    return `<div class="filters">${btn("dates",(d?f.label||"已选日期":"日期")+icon("dropdown",16),on(d))}
    ${btn("cats",(f.cats.length===1?f.cats[0]:f.cats.length?f.cats.length+" 个类别":"类别")+icon("dropdown",16),on(f.cats.length))}
    ${d||f.cats.length||f.q?btn("clear","重置"):""}</div>
    <div class="scroll"><div class="bar">共 ${arr.length} 笔<span>支出　<b>${money(total(arr))}</b> 元</span></div>
    ${rows(arr)||empty("没有匹配的支出",btn("clear","重置筛选","pill"))}</div>`;
}
function search(){
    return `<div class="top">${ib("back","back","返回")}<label class="field">${icon("search",19)}
    <input data-field="query" placeholder="搜索支出名称" value="${esc(filter.q)}" maxlength="100" type="search"></label></div>
    <div class="results" style="display:contents">${matches()}</div>`;
}
function grid(active,act,inc=0){
    return categories[inc].map(c=>btn(act+':'+c,badge(c,inc,25)+c+(active.includes(c)?icon("check",15):""),on(active.includes(c)))).join("");
}
function entry(){
    let d=draft;
    return `<div class="top">${ib('back','back','返回')}${seg(["支出","收入"],d.inc,"type")}${d.id?ib('delete','more','删除账目'):'<span class="iconBtn"></span>'}</div>
    <div class="scroll grid">${grid([d.cat],"cat",d.inc)}</div>${panel?editor():""}`;
}
function quick(){
    let list=data.filter(x=>!x.inc&&x.cat===draft.cat);
    return [...new Set(list.map(x=>x.name))].sort((a,b)=>list.filter(x=>x.name===b).length-list.filter(x=>x.name===a).length).slice(0,10);
}
function editor(){
    let d=draft,names=d.inc?[]:quick();
    return `<div class="panel">${btn("hide","","grip",'aria-label="收起面板"')}
    <label class="field value">¥ <input data-field="amount" inputmode="none" placeholder="0" value="${esc(d.amount)}">${ib("amountClear","close","清空金额")}</label>
    <div class="flex"><label class="field"><input data-field="name" placeholder="账目名称" maxlength="100" value="${esc(d.name)}"></label>
    ${btn("date",icon("calendar",17)+(d.date===today?"今天":md(d.date)),"pill")}</div>
    ${names.length?'<div class="chips">'+names.map((s,i)=>btn("quick:"+i,esc(s))).join("")+'</div>':""}
    <div class="keys">${[1,2,3,4,5,6,7,8,9,".",0,"erase"].map(k=>btn("key:"+k,k==="erase"?icon("erase",25):k,"",k==="erase"?'aria-label="退格"':'')).join("")}</div>
    ${d.id?btn('save','保存修改','primary fill'):'<div class="pair">'+btn('again','再记一笔','soft')+btn('save','保存','primary')+'</div>'}</div>`;
}
function settings(){
    let item=(act,k,label,sub="")=>btn(act,icon(k,21)+'　'+label+'<small>'+sub+'</small>'+icon('chevron_right',17),'setting');
    return `<div class="scroll pad"><h2 style="margin:24px 0 32px">设置</h2>
    <h3>账本与外观</h3><div class="box">${item("appearance","sun","外观",night?"深色":"浅色")}${item("manage","grid","类别管理")}${item("capture","bolt","自动记账","已关闭")}</div>
    <h3 style="margin-top:30px">数据保护</h3><div class="box">${item("export","out","导出数据")}${item("import","into","导入数据")}${item("copy","shield","自动副本","未开启")}</div>
    <p style="text-align:center;margin-top:34px"><small>记账星　1.6.2 · 界面预览</small></p></div>`;
}
function popup(){
    let body="",title="";
    const ok=btn('apply','确定','primary'),cancel=btn('dismiss','取消','soft');
    const choose=(a,b,c)=>btn(a,b+(c?icon("check",18):""),"option");
    const dateInput=(k,val)=>`<input type="date" aria-label="${k==='to'?'结束日期':'开始日期'}" min="2000-01-01" max="${today}" value="${val||''}" data-field="${k}">`;
    switch(sheet){
        case "picker":
            body=`<div class="split">${ib("year:-1","chevron_left","上一年")}<h3>${year}年</h3>${ib("year:1","chevron_right","下一年")}</div>
            <div class="months">${Array.from({length:12},(_,i)=>btn("month:"+year+"-"+digits(i+1),(i+1)+"月",on(month===year+"-"+digits(i+1)))).join("")}</div>${btn("month:"+current,"回到本月","primary fill")}`;break;
        case "date":title="交易日期";body=dateInput('date',pending.date);break;
        case "dates":
            title="选择日期";
            body='<div class="chips">'+["不限","近7天","本月","上月"].map((s,i)=>btn('range:'+i,s,on(i===0?!pending.from&&!pending.to:pending.label===s))).join("")+
            '</div><div class="pair"><label>开始日期'+dateInput("from",pending.from)+'</label><label>结束日期'+dateInput("to",pending.to)+'</label></div>';break;
        case "cats":title="选择类别";body=btn("uncheck","不限","pill")+'<div class="grid">'+grid(pending.cats,"check")+'</div>';break;
        case "delete":title="删除这笔账目？";body='<p>'+esc(draft.name)+'　¥ '+draft.amount+'</p><div class="pair">'+cancel+btn("remove","删除","danger")+'</div>';break;
        case "appearance":title="外观";body=choose("light","浅色",!night)+choose("dark","深色",night);break;
        case "manage":title="预设类别";body=seg(["支出","收入"],pending.inc,"previewType")+'<div class="grid">'+categories[pending.inc].map(c=>'<div style="display:grid;justify-items:center;gap:6px;padding:7px 0">'+badge(c,pending.inc)+c+'</div>').join("")+'</div>';break;
        case "reset":title="重置预览？";body='<p>清除这次试记的内容，恢复三版示例账目。</p><div class="pair">'+cancel+btn("restore","重置","primary")+'</div>';break;
        default:
            [title,body]={
                capture:["自动记账","微信与支付宝通知、支付宝实时页面识别均已关闭。"],
                export:["导出数据","完整账本备份（.accountbook）或 Excel 表格（.xlsx）"],
                import:["导入数据","整本恢复备份，或从 Excel / CSV 表格追加账目。"],
                copy:["自动副本","开启后会按计划在本地创建账本副本。"]
            }[sheet];
            body='<p>'+body+'</p><p>仅预览设置样式，不会请求权限或读写手机文件。</p>'+btn("dismiss","知道了","primary fill");
    }
    if(["date","dates","cats"].includes(sheet))body+='<div class="pair">'+cancel+ok+'</div>';
    return '<div class="mask"><section role="dialog" aria-label="'+(title||"选择月份")+'">'+btn("dismiss","","grip",'aria-label="收起"')+(title?'<h3>'+title+'</h3>':"")+body+'</section></div>';
}
function posKey(){return page+(page==="chart"?chart:"")}
function remember(){
    const offsets=positions[posKey()]||{};
    for(const el of all(".scroll"))offsets[el.closest(".device").dataset.style]=el.scrollTop;
    positions[posKey()]=offsets;
}
function render(save=true){
    if(save)remember();
    const v=view||(!wide.matches?1:0);
    document.body.classList.toggle("dark",night);
    tools(v);
    $("#studio").classList.toggle("single",!!v);
    const template={ledger,chart:charts,search,entry,settings}[page];
    $("#studio").innerHTML=(v?[v]:[1,2,3]).map(i=>`<article class="sample">
        ${btn("view:"+i,'<span class="flex"><span class="letter">'+"ABC"[i-1]+'</span><strong>'+styles[i]+'</strong><small>'+notes[i]+'</small></span>'+icon('expand',17),'caption')}
        <div class="device ${'abc'[i-1]}" data-style="${i}">
        ${template(i)}${["entry","search"].includes(page)?"":nav()}${sheet?popup():""}</div></article>`).join("");
    all(".scroll").forEach(el=>el.scrollTop=positions[posKey()]?.[el.closest(".device").dataset.style]||0);
}
function go(p){
    remember();page=p;sheet="";render(false);
}
function openSearch(opts={}){
    prev=page;filter={cats:[],q:"",...opts};positions.search=0;go("search");
}
function openEntry(id=0){
    const x=data.find(x=>x.id===id);
    draft=x?{...x,amount:String(x.fen/100)}:{inc:0,name:"",date:today,amount:"",cat:""};
    if(page!=="entry")origin=page;
    panel=!!x;positions.entry=0;go("entry");
    if(x)all(".grid .selected").forEach(el=>el.parentElement.scrollTop=el.offsetTop-el.parentElement.offsetTop);
}
function saveEntry(again){
    let d=draft;
    if(!d.name.trim())return toast("请填写账目名称");
    if(!d.cat||!d.amount||!(+d.amount>0))return toast("请输入有效金额");
    const x={id:d.id||serial++,name:d.name,inc:d.inc,fen:Math.round(+d.amount*100),date:d.date,cat:d.cat};
    if(d.id)data=data.map(old=>old.id===d.id?x:old);else data.unshift(x);
    day=0;
    if(again)openEntry();else go(origin);
    toast("已记入 "+ym(x.date.slice(0,7)));
}
function changeMonth(m){
    if(m>current||m<"2000-01")return;
    month=m;day=0;selected="";sheet="";
    positions.ledger=positions.chart0=positions.chart1=0;render(false);
}
function back(){
    if(sheet){sheet="";render()}
    else if(page==="entry")go(origin);
    else if(page==="search")go(prev);
}
function refreshPopup(){
    all(".mask").forEach(el=>{let y=el.querySelector(".grid")?.scrollTop||0;
        let parent=el.parentElement;el.outerHTML=popup();
        if(y)parent.querySelector(".mask .grid").scrollTop=y;
    });
}
function action(command){
    const [a,k]=command.split(":");
    const n=+k;
    switch(a){
        case "view":view=n;break;
        case "night":night=!night;break;
        case "restore":data=seed();sheet="";page="ledger";month=current;chart=day=0;selected="";positions={};return render(false);
        case "goto":
            if(k==="entry")return openEntry();
            if(k==="search")return openSearch();
            return go(k);
        case "back":case "dismiss":return back();
        case "month":return changeMonth(k);
        case "year":year=Math.min(2026,Math.max(2000,year+n));return refreshPopup();
        case "chart":remember();chart=n;return render(false);
        case "pick":selected=selected===k?"":k;break;
        case "rank":return openSearch({cats:[k],from:month+"-01",to:month+"-"+last(month),label:+month.slice(5)+"月"});
        case "day":return selectDay(day+n);
        case "detail":return openSearch({from:month+"-"+digits(n),to:month+"-"+digits(n),label:md(month+"-"+digits(n))});
        case "clear":filter={q:"",cats:[]};positions.search=0;return render(false);
        case "check":
            pending.cats=pending.cats.includes(k)?pending.cats.filter(c=>c!==k):[...pending.cats,k];
            return refreshPopup();
        case "uncheck":pending.cats=[];return refreshPopup();
        case "range":
            [pending.from,pending.to,pending.label]=[["","",""],["2026-12-23",today,"近7天"],["2026-12-01",today,"本月"],["2026-11-01","2026-11-30","上月"]][n];
            return refreshPopup();
        case "apply":
            if(sheet==="date"){
                if(!validDate(pending.date))return toast("请选择有效日期");
                draft.date=pending.date;
            }else{
                if([pending.from,pending.to].some(s=>s&&!validDate(s)))return toast("日期不在预览范围");
                if(pending.from&&pending.to&&pending.from>pending.to)return toast("开始日期不能晚于结束日期");
                if(!pending.label)pending.label=[pending.from,pending.to].map(s=>s?md(s):"").join(" – ");
                filter=pending;positions.search=0;sheet="";return render(false);
            }
            sheet="";break;
        case "edit":return openEntry(n);
        case "hide":panel=false;break;
        case "type":
            if(n===draft.inc)return;
            draft.inc=n;draft.cat="";panel=false;positions.entry=0;return render(false);
        case "cat":
            draft.cat=k;panel=true;render();
            for(const el of all(".scroll.grid .selected")){
                const parent=el.parentElement;
                const y=el.offsetTop-parent.offsetTop;
                if(y<parent.scrollTop||y+el.offsetHeight>parent.scrollTop+parent.clientHeight)parent.scrollTop=y;
            }
            return;
        case "quick":draft.name=quick()[n];all('[data-field=name]').forEach(el=>el.value=draft.name);return;
        case "amountClear":return setAmount("");
        case "key":return setAmount(k==="erase"?draft.amount.slice(0,-1):draft.amount+k);
        case "save":case "again":return saveEntry(a==="again");
        case "remove":data=data.filter(x=>x.id!==draft.id);day=0;return go(origin);
        case "light":case "dark":night=a==="dark";sheet="";break;
        case "previewType":pending.inc=n;return refreshPopup();
        default:
            sheet=a;year=+month.slice(0,4);
            pending=a==="date"?{date:draft.date}:a==="manage"?{inc:0}:{...filter};
    }
    render();
}
const validDate=s=>s&&s>="2000-01-01"&&s<=today;
function setAmount(s){
    if(s.startsWith("."))s="0"+s;
    if(/^\d{0,8}(\.\d{0,2})?$/.test(s))draft.amount=s;else toast("金额最多 8 位整数、2 位小数");
    all('[data-field=amount]').forEach(el=>el.value=draft.amount);
}
document.addEventListener("input",e=>{
    const k=e.target.dataset.field,v=e.target.value;
    if(k==="amount")return setAmount(v);
    all('[data-field="'+k+'"]').forEach(el=>{if(el!==e.target)el.value=v});
    if(k==="query"){
        filter.q=v;positions.search=0;
        const result=matches();
        all(".results").forEach(el=>el.innerHTML=result);
    }else if(k==="name")draft.name=v;
    else{pending[k]=v;pending.label=""}
});
document.addEventListener("click",e=>{
    if(e.target.classList.contains("mask"))return back();
    let el=e.target.closest("[data-act]");
    if(!el||el.disabled)return;
    action(el.dataset.act);
});
document.addEventListener("keydown",e=>{
    if(e.key==="Escape")return back();
    if(page!=="entry"||sheet||!panel||e.target.matches("input"))return;
    if(e.key==="Backspace"||/^[0-9.]$/.test(e.key)){
        e.preventDefault();action("key:"+(e.key==="Backspace"?"erase":e.key));
    }
});
let gesture;
// 拖动期间只更新折线游标、选中日期和按钮，不替换手势所在节点。
function selectDay(next){
    const {days,amounts,points}=trendData;
    if(day===next||next<1||next>days.length)return;
    day=next;
    const [x,y]=points[day-1],cost=amounts[day-1];
    for(const svg of all(".trend")){
        svg.querySelector("path:last-of-type").setAttribute("d","M"+x+" 0v127");
        const dot=svg.querySelector("circle");
        dot.setAttribute("cx",x);
        dot.setAttribute("cy",y);
        const title=svg.parentElement.querySelector("h3");
        title.firstChild.textContent=day+"日 · "+days[day-1].length+" 笔 ";
        title.querySelector("span").textContent="¥ "+money(cost);
        const [before,detail,after]=title.nextElementSibling.children;
        before.disabled=day===1;
        after.disabled=day===days.length;
        detail.disabled=!cost;
        detail.dataset.act="detail:"+day;
    }
}
function pointDay(e,rect){
    selectDay(1+Math.round(Math.max(0,Math.min(1,(e.clientX-rect.left)/rect.width))*(trendData.days.length-1)));
}
document.addEventListener("pointerdown",e=>{
    gesture=null;
    if(sheet||!e.target.closest(".scroll")||!["ledger","chart"].includes(page))return;
    let rect=e.target.closest(".trend")?.getBoundingClientRect();
    gesture={x:e.clientX,y:e.clientY,rect,id:e.pointerId};
    if(rect)pointDay(e,rect);
});
document.addEventListener("pointermove",e=>{
    if(gesture?.rect&&gesture.id===e.pointerId)pointDay(e,gesture.rect);
});
document.addEventListener("pointercancel",()=>gesture=null);
document.addEventListener("pointerup",e=>{
    let g=gesture;gesture=null;
    if(!g||g.rect||e.pointerId!==g.id)return;
    const dx=e.clientX-g.x;
    if(Math.abs(dx)<62||Math.abs(dx)<Math.abs(e.clientY-g.y)*1.5)return;
    const stop=event=>{event.stopImmediatePropagation();event.preventDefault()};
    document.addEventListener("click",stop,{once:true,capture:true});
    setTimeout(()=>document.removeEventListener("click",stop,true),120);
    if(page==="chart")return action(dx>0?"chart:0":"chart:1");
    const t=new Date(+month.slice(0,4),+month.slice(5)-1+(dx>0?-1:1),1);
    changeMonth(t.getFullYear()+"-"+digits(t.getMonth()+1));
});
wide.addEventListener("change",()=>render());
render(false);
