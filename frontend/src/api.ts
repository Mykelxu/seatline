export type Event={id:string;title:string;category:string;venue:string;start_at:string;price_cents:number;seat_count:number;description:string;available:number};
export type Seat={number:number;status:'AVAILABLE'|'HELD'|'SOLD';mine:boolean};
export type Hold={id:string;event_id:string;state:'HELD'|'EXPIRED'|'RELEASED'|'CONFIRMED';expires_at:string;server_now:string;seats:number[];title:string;price_cents:number};
export type Order={id:string;event_id:string;title:string;venue:string;start_at:string;total_cents:number;seats:number[]};
import {ApiError} from './errors';
import {demoRequest} from './demo';
export {ApiError};
export const demoMode=import.meta.env.VITE_DEMO_MODE==='true';
export const holdStorageKey=demoMode?'seatline-demo-hold':'seatline-hold';
export async function api<T>(path:string,options?:RequestInit):Promise<T>{
 if(demoMode)return demoRequest<T>(path,options);
 const response=await fetch('/api'+path,{credentials:'same-origin',...options,headers:{'Content-Type':'application/json',...options?.headers}});
 const value=await response.json().catch(()=>null);
 if(!response.ok)throw new ApiError(value?.message??value?.detail??`Request failed (${response.status})`,response.status);
 return value as T;
}
export const money=(cents:number)=>new Intl.NumberFormat('en-US',{style:'currency',currency:'USD',maximumFractionDigits:2}).format(cents/100);
export const seatLabel=(n:number)=>String.fromCharCode(65+Math.floor((n-1)/10))+((n-1)%10+1);
export const date=(value:string)=>new Date(value).toLocaleDateString('en-US',{month:'short',day:'numeric',year:'numeric',timeZone:'America/New_York'});
