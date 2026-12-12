// @vitest-environment jsdom
import {beforeEach,afterEach,expect,it,vi} from 'vitest';
import {demoRequest,resetDemo} from './demo';
import type {Event,Hold,Order} from './api';
beforeEach(()=>{resetDemo();vi.useFakeTimers();vi.setSystemTime(new Date('2026-12-11T12:00:00Z'))});
afterEach(()=>vi.useRealTimers());
const options=(body:unknown,key:string)=>({method:'POST',body:JSON.stringify(body),headers:{'Idempotency-Key':key}});
async function hold(){const events=await demoRequest<Event[]>('/events');return demoRequest<Hold>('/holds',options({eventId:events[0].id,seats:[1,2]},'hold-1'))}
it('reserves seats, replays submission, and saves exactly one demo order',async()=>{
 const h=await hold();expect((await hold()).id).toBe(h.id);
 const body={holdId:h.id,approved:true};const first=await demoRequest<{id:string}>('/checkout',options(body,'buy-1'));
 const replay=await demoRequest<{id:string}>('/checkout',options(body,'buy-1'));expect(replay.id).toBe(first.id);
 const orders=await demoRequest<Order[]>('/orders');expect(orders).toHaveLength(1);expect(orders[0].total_cents).toBe(7000);
});
it('rejects a duplicate seat hold and a conflicting retry key',async()=>{
 const h=await hold();await expect(demoRequest('/holds',options({eventId:h.event_id,seats:[1]},'other'))).rejects.toMatchObject({status:409});
 await expect(demoRequest('/holds',options({eventId:h.event_id,seats:[3]},'hold-1'))).rejects.toMatchObject({status:409});
});
it('keeps declined reservations and rejects expired checkout',async()=>{
 const h=await hold();await expect(demoRequest('/checkout',options({holdId:h.id,approved:false},'buy'))).rejects.toMatchObject({status:402});
 expect(await demoRequest<Order[]>('/orders')).toHaveLength(0);
 vi.advanceTimersByTime(121000);
 expect((await demoRequest<Hold>('/holds/'+h.id)).state).toBe('EXPIRED');
 await expect(demoRequest('/checkout',options({holdId:h.id,approved:true},'buy'))).rejects.toMatchObject({status:409});
});
it('resets only demo state',async()=>{localStorage.setItem('seatline-hold','real-hold');await hold();resetDemo();expect(await demoRequest('/orders')).toEqual([]);expect(localStorage.getItem('seatline-hold')).toBe('real-hold')});
