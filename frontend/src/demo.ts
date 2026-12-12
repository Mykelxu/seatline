import type {Event,Hold,Order,Seat} from './api';
import {ApiError} from './errors';

// Local interaction model for the static showcase. This does not emulate database locking,
// shared inventory, Redis admission limits, authentication, or real payments.
const STORE='seatline-demo-v1';
type StoredHold=Hold&{state:Hold['state']};
type Replay={signature:string;kind:'hold'|'order';id:string};
type Data={version:1;events:Event[];holds:StoredHold[];orders:Order[];requests:Record<string,Replay>};
const stamp=()=>new Date().toISOString();

function seed():Data {
 return {version:1,holds:[],orders:[],requests:{},events:[
  {id:'11111111-1111-1111-1111-111111111111',title:'After Hours',category:'LIVE MUSIC',venue:'The Foundry · Atlanta',start_at:'2027-03-20T23:00:00Z',price_cents:3500,seat_count:60,description:'An intimate evening of electronic music, warm lights, and a room that moves together.',available:60},
  {id:'22222222-2222-2222-2222-222222222222',title:'Build / Break',category:'TECH & IDEAS',venue:'Midtown Studio · Atlanta',start_at:'2027-03-27T17:00:00Z',price_cents:2000,seat_count:80,description:'A gathering for people who build things. Talks, live demos, and conversations worth staying for.',available:80},
  {id:'33333333-3333-3333-3333-333333333333',title:'Sunday in Blue',category:'JAZZ SESSION',venue:'The Listening Room · Atlanta',start_at:'2027-04-04T20:00:00Z',price_cents:2800,seat_count:50,description:'An afternoon of jazz, improvisation, and close listening. Every seat is a good one.',available:50}
 ]};
}
function read():Data {
 try{const raw=localStorage.getItem(STORE);if(raw){const data=JSON.parse(raw) as Data;if(data.version===1&&Array.isArray(data.events)&&Array.isArray(data.holds)&&Array.isArray(data.orders)&&data.requests)return data}}
 catch{/* A reset is safe here: only local sample data is stored. */}
 return seed();
}
function save(data:Data){try{localStorage.setItem(STORE,JSON.stringify(data))}catch{throw new ApiError('Browser storage is unavailable. Allow local storage to use the interactive demo.',503)}}
export function resetDemo(){localStorage.removeItem(STORE);localStorage.removeItem('seatline-demo-hold')}
function requireEvent(data:Data,id:string){const event=data.events.find(e=>e.id===id);if(!event)throw new ApiError('Event not found',404);return event}
function state(hold:StoredHold):Hold['state']{return hold.state==='HELD'&&Date.parse(hold.expires_at)<=Date.now()?'EXPIRED':hold.state}
function view(hold:StoredHold):Hold{return {...hold,state:state(hold),server_now:stamp()}}
function seats(data:Data,event:Event):Seat[]{
 return Array.from({length:event.seat_count},(_,i)=>{
  const number=i+1;
  if(data.orders.some(o=>o.event_id===event.id&&o.seats.includes(number)))return {number,status:'SOLD',mine:false};
  const held=data.holds.some(h=>h.event_id===event.id&&state(h)==='HELD'&&h.seats.includes(number));
  return {number,status:held?'HELD':'AVAILABLE',mine:held};
 });
}
function replay(data:Data,key:string,signature:string):Replay|undefined {
 if(!key||key.length>200)throw new ApiError('A request key is required',400);
 const prior=data.requests[key];if(prior&&prior.signature!==signature)throw new ApiError('Idempotency key was used for a different request',409);
 return prior;
}

export async function demoRequest<T>(path:string,options?:RequestInit):Promise<T>{
 // All changes complete synchronously within one JS task. Cross-tab/distributed guarantees
 // belong to the real backend and are intentionally not claimed by this adapter.
 const data=read(),method=options?.method??'GET';
 const headers=new Headers(options?.headers);const key=headers.get('Idempotency-Key')??'';
 let body:Record<string,unknown>={};
 if(options?.body){try{body=JSON.parse(String(options.body))}catch{throw new ApiError('Invalid JSON',400)}}
 let result:unknown;
 if(path==='/session'&&method==='POST'){save(data);result={ready:true}}
 else if(path==='/events'&&method==='GET')result=data.events.map(event=>({...event,available:seats(data,event).filter(s=>s.status==='AVAILABLE').length}));
 else if(/^\/events\/[^/]+\/seats$/.test(path)&&method==='GET')result={seats:seats(data,requireEvent(data,path.split('/')[2])),server_now:stamp()};
 else if(path==='/holds'&&method==='POST'){
  const event=requireEvent(data,String(body.eventId));const selected=body.seats;
  if(!Array.isArray(selected)||selected.length<1||selected.length>6||selected.some(n=>!Number.isInteger(n)||n<1||n>event.seat_count)||new Set(selected).size!==selected.length)throw new ApiError('Choose 1–6 valid, distinct seats',400);
  const numbers=[...selected].sort((a,b)=>a-b) as number[],signature='hold:'+event.id+':'+numbers.join(',');
  const prior=replay(data,key,signature);
  if(prior){const hold=data.holds.find(h=>h.id===prior.id);if(!hold)throw new ApiError('Reservation not found',404);result=view(hold)}
  else{
   const current=seats(data,event);if(numbers.some(n=>current[n-1].status!=='AVAILABLE'))throw new ApiError('Some seats were just reserved. Choose another seat.',409);
   const hold:StoredHold={id:crypto.randomUUID(),event_id:event.id,title:event.title,price_cents:event.price_cents,state:'HELD',expires_at:new Date(Date.now()+120000).toISOString(),server_now:stamp(),seats:numbers};
   data.holds.push(hold);data.requests[key]={signature,kind:'hold',id:hold.id};save(data);result=view(hold);
  }
 }
 else if(/^\/holds\/[^/]+$/.test(path)){
  const hold=data.holds.find(h=>h.id===path.split('/')[2]);if(!hold)throw new ApiError('Reservation not found',404);
  if(method==='DELETE'){if(hold.state==='CONFIRMED')throw new ApiError('Confirmed orders cannot be released',409);hold.state='RELEASED';save(data);result={released:true}}
  else if(method==='GET')result=view(hold);else throw new ApiError('Unsupported operation',405);
 }
 else if(path==='/checkout'&&method==='POST'){
  if(typeof body.approved!=='boolean')throw new ApiError('approved is required',400);
  const signature='checkout:'+String(body.holdId);const prior=replay(data,key,signature);
  if(prior)result={id:prior.id,created:false};
  else{
   const hold=data.holds.find(h=>h.id===body.holdId);if(!hold)throw new ApiError('Reservation not found',404);
   const existing=data.orders.find(o=>data.holds.find(h=>h.id===body.holdId)?.state==='CONFIRMED'&&o.event_id===hold.event_id&&o.seats.join(',')===hold.seats.join(','));
   if(existing){data.requests[key]={signature,kind:'order',id:existing.id};save(data);result={id:existing.id,created:false}}
   else{
    if(state(hold)!=='HELD')throw new ApiError('Your reservation expired. Please choose seats again.',409);
    if(!body.approved)throw new ApiError('Simulated payment declined. Your seats remain held until expiry.',402);
    const event=requireEvent(data,hold.event_id);
    const order:Order={id:crypto.randomUUID(),event_id:event.id,title:event.title,venue:event.venue,start_at:event.start_at,total_cents:event.price_cents*hold.seats.length,seats:[...hold.seats]};
    hold.state='CONFIRMED';data.orders.unshift(order);data.requests[key]={signature,kind:'order',id:order.id};save(data);result={id:order.id,created:true};
   }
  }
 }
 else if(path==='/orders'&&method==='GET')result=data.orders;
 else if(path==='/organizer/events'&&method==='POST'){
  if(headers.get('X-Organizer-Key')!=='demo')throw new ApiError('Use the organizer key demo in this browser preview.',401);
  const count=Number(body.seats),cents=Number(body.priceCents),start=String(body.startAt);
  if(typeof body.title!=='string'||!body.title.trim()||body.title.length>80||typeof body.venue!=='string'||!body.venue.trim()||!Number.isInteger(count)||count<10||count>120||!Number.isInteger(cents)||cents<100||cents>50000||!Number.isFinite(Date.parse(start))||Date.parse(start)<=Date.now())throw new ApiError('Use a future date, 10–120 seats, and a price between $1 and $500.',400);
  const event:Event={id:crypto.randomUUID(),title:body.title,category:String(body.category),venue:body.venue,start_at:start,price_cents:cents,seat_count:count,description:String(body.description??''),available:count};
  data.events.push(event);save(data);result={id:event.id};
 }
 else throw new ApiError('Demo route not found',404);
 return structuredClone(result) as T;
}
