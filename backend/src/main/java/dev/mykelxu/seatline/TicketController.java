package dev.mykelxu.seatline;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletResponse;

@RestController
@RequestMapping("/api")
public class TicketController {
 private final BookingService service;private final AdmissionLimiter limiter;private final String organizerKey;
 public TicketController(BookingService service,AdmissionLimiter limiter,@Value("${seatline.organizer-key}") String key){this.service=service;this.limiter=limiter;this.organizerKey=key;}
 public record HoldRequest(UUID eventId,List<Integer> seats){}
 public record CheckoutRequest(UUID holdId,Boolean approved){}
 public record EventRequest(String title,String category,String venue,Instant startAt,int priceCents,int seats,String description){}
 @PostMapping("/session") public Object session(@CookieValue(value="seatline_session",required=false) UUID existing,HttpServletResponse response){
  UUID id=existing==null?UUID.randomUUID():existing;
  response.addHeader("Set-Cookie",ResponseCookie.from("seatline_session",id.toString()).httpOnly(true).sameSite("Strict").path("/api").maxAge(Duration.ofDays(1)).build().toString());return Map.of("ready",true);
 }
 @GetMapping("/events") public Object events(){return service.events();}
 @GetMapping("/events/{id}/seats") public Object seats(@PathVariable UUID id,@CookieValue("seatline_session") UUID session){return service.seats(id,session);}
 @PostMapping("/holds") public ResponseEntity<?> hold(@RequestBody HoldRequest body,@CookieValue("seatline_session") UUID session,@RequestHeader("Idempotency-Key") String key){
  if(body.eventId()==null)throw BookingService.bad("eventId is required");limiter.check(session,"hold");
  var result=service.hold(session,body.eventId(),body.seats(),key);return ResponseEntity.status(result.created()?201:200).body(service.holdView(session,result.id()));
 }
 @GetMapping("/holds/{id}") public Object hold(@PathVariable UUID id,@CookieValue("seatline_session") UUID session){return service.holdView(session,id);}
 @DeleteMapping("/holds/{id}") public Object release(@PathVariable UUID id,@CookieValue("seatline_session") UUID session){limiter.check(session,"release");service.release(session,id);return Map.of("released",true);}
 @PostMapping("/checkout") public ResponseEntity<?> checkout(@RequestBody CheckoutRequest body,@CookieValue("seatline_session") UUID session,@RequestHeader("Idempotency-Key") String key){
  if(body.holdId()==null||body.approved()==null)throw BookingService.bad("holdId and approved are required");limiter.check(session,"checkout");
  var result=service.checkout(session,body.holdId(),key,body.approved());return ResponseEntity.status(result.created()?201:200).body(Map.of("id",result.id(),"created",result.created()));
 }
 @GetMapping("/orders") public Object orders(@CookieValue("seatline_session") UUID session){return service.orders(session);}
 @PostMapping("/organizer/events") public Object create(@RequestBody EventRequest body,@RequestHeader("X-Organizer-Key") String key){
  if(!MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),organizerKey.getBytes(StandardCharsets.UTF_8)))throw BookingService.problem(HttpStatus.UNAUTHORIZED,"Organizer key is invalid");
  return Map.of("id",service.createEvent(body.title(),body.category(),body.venue(),body.startAt(),body.priceCents(),body.seats(),body.description()));
 }
 @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<?> error(ResponseStatusException error){return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",Objects.toString(error.getReason(),"Request failed")));}
}
