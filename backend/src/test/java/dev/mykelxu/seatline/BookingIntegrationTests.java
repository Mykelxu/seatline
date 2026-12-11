package dev.mykelxu.seatline;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.time.*;
import java.net.*;
import java.net.http.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class BookingIntegrationTests {
 @Autowired BookingService service;@Autowired JdbcTemplate db;@Autowired ObjectMapper json;
 @Value("${local.server.port}") int port;UUID event;UUID session;
 @BeforeEach void setup(){
  assertEquals("seatline_test",db.queryForObject("SELECT current_database()",String.class));
  db.execute("TRUNCATE requests,tickets,event_seats,orders,holds,events CASCADE");
  event=service.createEvent("Test concert","LIVE MUSIC","Test venue",Instant.now().plusSeconds(86400),2500,20,"Integration fixture");session=UUID.randomUUID();
 }
 UUID hold(int...seats){return service.hold(session,event,Arrays.stream(seats).boxed().toList(),UUID.randomUUID().toString()).id();}
 @Test void oneWinnerWhenFortyBuyersRaceForTheSameSeat() throws Exception {
  AtomicInteger winners=new AtomicInteger(),conflicts=new AtomicInteger();ExecutorService pool=Executors.newFixedThreadPool(8);
  try{List<Future<?>> tasks=new ArrayList<>();for(int i=0;i<40;i++)tasks.add(pool.submit(()->{
   try{service.hold(UUID.randomUUID(),event,List.of(1),UUID.randomUUID().toString());winners.incrementAndGet();}
   catch(ResponseStatusException e){assertEquals(409,e.getStatusCode().value());conflicts.incrementAndGet();}
  }));for(var task:tasks)task.get(20,TimeUnit.SECONDS);}finally{pool.shutdownNow();}
  assertEquals(1,winners.get());assertEquals(39,conflicts.get());
 }
 @Test void aMultiSeatReservationIsAtomic(){
  hold(2);assertThrows(ResponseStatusException.class,()->service.hold(UUID.randomUUID(),event,List.of(1,2),"pair"));
  assertNotNull(hold(1));assertEquals(2,db.queryForObject("SELECT count(*) FROM holds",Integer.class));
 }
 @Test void concurrentMatchingSubmissionsReturnOneReservation() throws Exception {
  ExecutorService pool=Executors.newFixedThreadPool(6);Set<UUID> ids=new HashSet<>();int created=0;
  try{List<Future<BookingService.Created>> tasks=new ArrayList<>();for(int i=0;i<12;i++)tasks.add(pool.submit(()->service.hold(session,event,List.of(1,2),"same-key")));
   for(var task:tasks){var result=task.get(20,TimeUnit.SECONDS);ids.add(result.id());if(result.created())created++;}
  }finally{pool.shutdownNow();}assertEquals(1,ids.size());assertEquals(1,created);
  assertThrows(ResponseStatusException.class,()->service.hold(session,event,List.of(3),"same-key"));
 }
 @Test void checkoutRetriesCreateOneOrderAndOneTicketPerSeat() throws Exception {
  UUID id=hold(1,2);ExecutorService pool=Executors.newFixedThreadPool(6);Set<UUID> ids=new HashSet<>();
  try{List<Future<BookingService.Created>> tasks=new ArrayList<>();for(int i=0;i<12;i++)tasks.add(pool.submit(()->service.checkout(session,id,"checkout",true)));
   for(var task:tasks)ids.add(task.get(20,TimeUnit.SECONDS).id());
  }finally{pool.shutdownNow();}assertEquals(1,ids.size());
  assertEquals(1,db.queryForObject("SELECT count(*) FROM orders",Integer.class));assertEquals(2,db.queryForObject("SELECT count(*) FROM tickets",Integer.class));
  assertEquals(5000,db.queryForObject("SELECT total_cents FROM orders",Integer.class));
  assertEquals(ids.iterator().next(),service.checkout(session,id,"different-checkout-key",true).id());
 }
 @Test void oneCheckoutKeyCannotPurchaseTwoDifferentHolds(){
  UUID first=hold(1),second=hold(2);service.checkout(session,first,"checkout",true);
  var error=assertThrows(ResponseStatusException.class,()->service.checkout(session,second,"checkout",true));assertEquals(409,error.getStatusCode().value());
  assertEquals(1,db.queryForObject("SELECT count(*) FROM orders",Integer.class));
 }
 @Test void expiredSeatsCanBeReclaimedAndOldHolderCannotCheckout(){
  UUID first=hold(1);expire(first);
  assertEquals("EXPIRED",service.holdView(session,first).get("state"));
  var other=UUID.randomUUID();UUID replacement=service.hold(other,event,List.of(1),"new").id();
  assertThrows(ResponseStatusException.class,()->service.checkout(session,first,"late",true));
  service.checkout(other,replacement,"winner",true);
  assertEquals(1,db.queryForObject("SELECT count(*) FROM tickets",Integer.class));
 }
 @Test void expirationBlocksCheckoutWithoutWaitingForCleanup(){
  UUID id=hold(1);expire(id);
  assertThrows(ResponseStatusException.class,()->service.checkout(session,id,"late",true));
  assertEquals(0,db.queryForObject("SELECT count(*) FROM orders",Integer.class));
 }
 @Test void declinedPaymentKeepsReservationAndCreatesNoOrder(){
  UUID id=hold(1);var error=assertThrows(ResponseStatusException.class,()->service.checkout(session,id,"declined",false));assertEquals(402,error.getStatusCode().value());
  assertEquals("HELD",service.holdView(session,id).get("state"));assertEquals(0,service.orders(session).size());
  service.checkout(session,id,"approved",true);assertEquals(1,service.orders(session).size());
 }
 @Test void releaseFreesSeatsButCannotUndoAnOrder(){
  UUID id=hold(1);service.release(session,id);assertNotNull(hold(1));
  UUID next=hold(2);service.checkout(session,next,"buy",true);assertThrows(ResponseStatusException.class,()->service.release(session,next));
 }
 @Test void anonymousSessionsCannotReadOrPurchaseAnotherSessionsHold(){
  UUID id=hold(1),other=UUID.randomUUID();assertThrows(ResponseStatusException.class,()->service.holdView(other,id));
  assertThrows(ResponseStatusException.class,()->service.checkout(other,id,"theft",true));
  assertThrows(ResponseStatusException.class,()->service.release(other,id));assertTrue(service.orders(other).isEmpty());
 }
 @Test void invalidSeatListsAreRejected(){
  for(var seats:List.of(List.<Integer>of(),List.of(1,1),List.of(0),List.of(21),List.of(1,2,3,4,5,6,7)))assertThrows(ResponseStatusException.class,()->service.hold(session,event,seats,"bad"));
 }
 @Test void httpSessionFlowValidationAndOrganizerProtection() throws Exception {
  var client=client();assertEquals(200,send(client,"POST","/api/session",null,null).statusCode());
  String body=json.writeValueAsString(Map.of("eventId",event,"seats",List.of(1)));
  var response=send(client,"POST","/api/holds",body,"web-hold");assertEquals(201,response.statusCode(),response.body());
  String hold=json.readTree(response.body()).path("id").asText();
  assertEquals(200,send(client,"POST","/api/holds",body,"web-hold").statusCode());
  var checkout=send(client,"POST","/api/checkout",json.writeValueAsString(Map.of("holdId",hold,"approved",true)),"web-buy");assertEquals(201,checkout.statusCode(),checkout.body());
  assertEquals(200,send(client,"GET","/api/orders",null,null).statusCode());
  assertEquals(400,send(client,"POST","/api/holds","{broken","bad").statusCode());
  String organizerBody=json.writeValueAsString(Map.of("title","Unauthorized event","category","LIVE MUSIC","venue","Test venue","startAt",Instant.now().plusSeconds(86400).toString(),"priceCents",2000,"seats",20,"description","Test"));
  var unauthorized=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/organizer/events")).header("Content-Type","application/json").header("X-Organizer-Key","wrong").POST(HttpRequest.BodyPublishers.ofString(organizerBody)).build();
  assertEquals(401,client.send(unauthorized,HttpResponse.BodyHandlers.ofString()).statusCode());
 }
 @Test void redisAtomicallyLimitsBookingAttempts() throws Exception {
  var client=client();send(client,"POST","/api/session",null,null);String body=json.writeValueAsString(Map.of("eventId",event,"seats",List.of(1)));
  for(int i=0;i<30;i++){var r=send(client,"POST","/api/holds",body,"limit");assertTrue(r.statusCode()==200||r.statusCode()==201,r.body());}
  assertEquals(429,send(client,"POST","/api/holds",body,"limit").statusCode());
 }
 private void expire(UUID id){db.update("UPDATE holds SET expires_at=clock_timestamp()-interval '1 second' WHERE id=?",id);db.update("UPDATE event_seats SET held_until=clock_timestamp()-interval '1 second' WHERE hold_id=?",id);}
 private HttpClient client(){return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();}
 private HttpResponse<String> send(HttpClient client,String method,String path,String body,String key)throws Exception{
  var b=HttpRequest.newBuilder(URI.create("http://localhost:"+port+path)).header("Content-Type","application/json").method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body));
  if(key!=null)b.header("Idempotency-Key",key);return client.send(b.build(),HttpResponse.BodyHandlers.ofString());
 }
}
