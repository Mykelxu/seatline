// @vitest-environment jsdom
import {afterEach,expect,it,vi} from 'vitest';
import {api,ApiError,money,seatLabel} from './api';
afterEach(()=>vi.unstubAllGlobals());
it('formats seat rows and money consistently',()=>{expect(seatLabel(1)).toBe('A1');expect(seatLabel(10)).toBe('A10');expect(seatLabel(11)).toBe('B1');expect(money(3500)).toBe('$35.00')});
it('includes same-origin session cookies and preserves request keys',async()=>{
 const fetch=vi.fn().mockResolvedValue({ok:true,json:async()=>({id:'hold'})});vi.stubGlobal('fetch',fetch);
 await api('/holds',{method:'POST',headers:{'Idempotency-Key':'retry-safe'},body:'{}'});
 expect(fetch.mock.calls[0][1].credentials).toBe('same-origin');expect(fetch.mock.calls[0][1].headers['Idempotency-Key']).toBe('retry-safe');
});
it('exposes seat conflicts with their status and server message',async()=>{
 vi.stubGlobal('fetch',vi.fn().mockResolvedValue({ok:false,status:409,json:async()=>({message:'Seat already held'})}));
 try{await api('/holds');throw Error('Expected rejection')}catch(error){expect(error).toBeInstanceOf(ApiError);expect((error as ApiError).status).toBe(409);expect((error as Error).message).toBe('Seat already held')}
});
