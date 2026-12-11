package dev.mykelxu.seatline;

import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
public class BookingService {
 private final JdbcTemplate db;
 private final int ttl;
 public BookingService(JdbcTemplate db,@Value("${seatline.hold-seconds}") int ttl){
  if(ttl<1||ttl>600)throw new IllegalArgumentException("Hold duration must be 1–600 seconds");
  this.db=db;this.ttl=ttl;
 }
 public record Created(UUID id,boolean created){}
 static ResponseStatusException problem(HttpStatus status,String message){return new ResponseStatusException(status,message);}
 static ResponseStatusException conflict(String message){return problem(HttpStatus.CONFLICT,message);}
 static ResponseStatusException bad(String message){return problem(HttpStatus.BAD_REQUEST,message);}

 public List<Map<String,Object>> events(){
  return db.query("""
   SELECT e.*,count(s.seat_no) FILTER(WHERE s.order_id IS NULL AND (s.held_until IS NULL OR s.held_until<=clock_timestamp())) AS available
   FROM events e JOIN event_seats s ON s.event_id=e.id GROUP BY e.id ORDER BY e.start_at
   """,(rs,n)->eventView(rs));
 }
 private Map<String,Object> eventView(ResultSet rs)throws SQLException{
  Map<String,Object> m=new LinkedHashMap<>();
  for(String key:List.of("id","title","category","venue","price_cents","seat_count","description","available"))m.put(key,rs.getObject(key));
  m.put("start_at",rs.getTimestamp("start_at").toInstant().toString());return m;
 }
 public Map<String,Object> seats(UUID event,UUID session){
  var rows=db.queryForList("SELECT id FROM events WHERE id=?",event);
  if(rows.isEmpty())throw problem(HttpStatus.NOT_FOUND,"Event not found");
  var seats=db.query("""
   SELECT s.seat_no,CASE WHEN s.order_id IS NOT NULL THEN 'SOLD'
    WHEN s.held_until>clock_timestamp() THEN 'HELD' ELSE 'AVAILABLE' END status,
    COALESCE(h.session_id=? AND s.held_until>clock_timestamp() AND s.order_id IS NULL,false) mine
   FROM event_seats s LEFT JOIN holds h ON h.id=s.hold_id WHERE s.event_id=? ORDER BY s.seat_no
   """,(rs,n)->Map.of("number",rs.getInt(1),"status",rs.getString(2),"mine",rs.getBoolean(3)),session,event);
  return Map.of("seats",seats,"server_now",Instant.now().toString());
 }
 private Optional<UUID> replay(UUID session,String key,String operation,String fingerprint){
  if(key==null||key.isBlank()||key.length()>200)throw bad("Idempotency-Key must contain 1–200 characters");
  // Transaction-scoped serialization only for this session/key; hash collisions merely serialize unrelated requests.
  db.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",session+":"+key);
  var rows=db.queryForList("SELECT * FROM requests WHERE session_id=? AND request_key=?",session,key);
  if(rows.isEmpty())return Optional.empty();
  var row=rows.get(0);
  if(!operation.equals(row.get("operation"))||!fingerprint.equals(row.get("fingerprint")))throw conflict("Idempotency key was used for a different request");
  return Optional.of((UUID)row.get("response_id"));
 }
 private void remember(UUID session,String key,String operation,String fingerprint,UUID response){
  db.update("INSERT INTO requests VALUES (?,?,?,?,?)",session,key,operation,fingerprint,response);
 }
 @Transactional
 public Created hold(UUID session,UUID event,List<Integer> requested,String key){
  if(requested==null||requested.isEmpty()||requested.size()>6||requested.stream().anyMatch(Objects::isNull))throw bad("Choose 1–6 seats");
  var numbers=requested.stream().sorted().distinct().toList();
  if(numbers.size()!=requested.size()||numbers.get(0)<1||numbers.get(numbers.size()-1)>120)throw bad("Invalid or duplicate seats");
  String fingerprint=event+":"+numbers;
  var prior=replay(session,key,"HOLD",fingerprint);if(prior.isPresent())return new Created(prior.get(),false);
  String marks=String.join(",",Collections.nCopies(numbers.size(),"?"));
  List<Object> args=new ArrayList<>();args.add(event);args.addAll(numbers);
  var locked=db.queryForList("SELECT seat_no,order_id,(held_until>clock_timestamp()) AS occupied FROM event_seats WHERE event_id=? AND seat_no IN ("+marks+") ORDER BY seat_no FOR UPDATE",args.toArray());
  if(locked.size()!=numbers.size())throw bad("One or more seats do not exist");
  for(var seat:locked)if(seat.get("order_id")!=null||Boolean.TRUE.equals(seat.get("occupied")))throw conflict("Some seats were just reserved. Choose another seat.");
  UUID id=UUID.randomUUID();
  db.update("INSERT INTO holds(id,event_id,session_id,state,expires_at) VALUES (?,?,?,'HELD',clock_timestamp()+(? * interval '1 second'))",id,event,session,ttl);
  for(int number:numbers)db.update("UPDATE event_seats SET hold_id=?,held_until=(SELECT expires_at FROM holds WHERE id=?) WHERE event_id=? AND seat_no=?",id,id,event,number);
  remember(session,key,"HOLD",fingerprint,id);return new Created(id,true);
 }
 public Map<String,Object> holdView(UUID session,UUID id){
  var rows=db.queryForList("""
   SELECT h.*,e.title,e.price_cents,e.venue,e.start_at,
   CASE WHEN h.state='HELD' AND h.expires_at<=clock_timestamp() THEN 'EXPIRED' ELSE h.state END AS display_state
   FROM holds h JOIN events e ON e.id=h.event_id WHERE h.id=? AND h.session_id=?
   """,id,session);
  if(rows.isEmpty())throw problem(HttpStatus.NOT_FOUND,"Reservation not found");
  var h=rows.get(0);Map<String,Object> result=new LinkedHashMap<>();
  for(String k:List.of("id","event_id","title","venue","price_cents"))result.put(k,h.get(k));
  result.put("state",h.get("display_state"));result.put("expires_at",((Timestamp)h.get("expires_at")).toInstant().toString());
  result.put("server_now",Instant.now().toString());
  result.put("seats",db.queryForList("SELECT seat_no FROM event_seats WHERE hold_id=? ORDER BY seat_no",Integer.class,id));
  // A reclaimed expired reservation may no longer own seats; its state still remains EXPIRED.
  return result;
 }
 @Transactional
 public Created checkout(UUID session,UUID hold,String key,boolean approved){
  var prior=replay(session,key,"CHECKOUT",hold.toString());if(prior.isPresent())return new Created(prior.get(),false);
  var rows=db.queryForList("SELECT * FROM holds WHERE id=? AND session_id=? FOR UPDATE",hold,session);
  if(rows.isEmpty())throw problem(HttpStatus.NOT_FOUND,"Reservation not found");
  var reservation=rows.get(0);
  var existing=db.queryForList("SELECT id FROM orders WHERE hold_id=?",hold);
  if(!existing.isEmpty()){
   UUID id=(UUID)existing.get(0).get("id");remember(session,key,"CHECKOUT",hold.toString(),id);return new Created(id,false);
  }
  if(!reservation.get("state").equals("HELD"))throw conflict("This reservation is no longer active");
  var seats=db.queryForList("SELECT seat_no,order_id FROM event_seats WHERE hold_id=? ORDER BY seat_no FOR UPDATE",hold);
  if(seats.isEmpty()||seats.stream().anyMatch(s->s.get("order_id")!=null))throw conflict("Reservation has expired");
  // Check the deadline after acquiring every seat lock, not before waiting for locks.
  Boolean live=db.queryForObject("SELECT expires_at>clock_timestamp() FROM holds WHERE id=?",Boolean.class,hold);
  if(!Boolean.TRUE.equals(live))throw conflict("Your reservation expired. Please choose seats again.");
  if(!approved)throw problem(HttpStatus.PAYMENT_REQUIRED,"Simulated payment declined. Your seats remain held until expiry.");
  UUID event=(UUID)reservation.get("event_id");UUID order=UUID.randomUUID();
  int unit=db.queryForObject("SELECT price_cents FROM events WHERE id=?",Integer.class,event);
  db.update("INSERT INTO orders(id,hold_id,event_id,session_id,total_cents) VALUES (?,?,?,?,?)",order,hold,event,session,unit*seats.size());
  for(var seat:seats){
   int no=(Integer)seat.get("seat_no");
   db.update("INSERT INTO tickets VALUES (?,?,?,?)",UUID.randomUUID(),order,event,no);
   db.update("UPDATE event_seats SET order_id=?,held_until=NULL WHERE event_id=? AND seat_no=?",order,event,no);
  }
  int updated=db.update("UPDATE holds SET state='CONFIRMED' WHERE id=? AND expires_at>clock_timestamp()",hold);
  if(updated!=1)throw conflict("Reservation expired during checkout; no order was created");
  remember(session,key,"CHECKOUT",hold.toString(),order);return new Created(order,true);
 }
 @Transactional
 public void release(UUID session,UUID hold){
  var rows=db.queryForList("SELECT state FROM holds WHERE id=? AND session_id=? FOR UPDATE",hold,session);
  if(rows.isEmpty())throw problem(HttpStatus.NOT_FOUND,"Reservation not found");
  if(rows.get(0).get("state").equals("CONFIRMED"))throw conflict("Confirmed orders cannot be released");
  db.update("UPDATE event_seats SET hold_id=NULL,held_until=NULL WHERE hold_id=? AND order_id IS NULL",hold);
  db.update("UPDATE holds SET state='RELEASED' WHERE id=?",hold);
 }
 public List<Map<String,Object>> orders(UUID session){
  return db.query("""
   SELECT o.*,e.title,e.venue,e.start_at,array_agg(t.seat_no ORDER BY t.seat_no) AS seats
   FROM orders o JOIN events e ON e.id=o.event_id JOIN tickets t ON t.order_id=o.id
   WHERE o.session_id=? GROUP BY o.id,e.id ORDER BY o.created_at DESC LIMIT 100
   """,(rs,n)->{
    Map<String,Object> m=new LinkedHashMap<>();for(String k:List.of("id","event_id","title","venue","total_cents"))m.put(k,rs.getObject(k));
    m.put("seats",rs.getArray("seats").getArray());m.put("start_at",rs.getTimestamp("start_at").toInstant().toString());return m;
   },session);
 }
 @Transactional
 public UUID createEvent(String title,String category,String venue,Instant start,int cents,int count,String description){
  if(title==null||title.isBlank()||title.length()>80||venue==null||venue.isBlank()||venue.length()>100||category==null||category.isBlank()||category.length()>30||description==null||description.length()>500||start==null||start.isBefore(Instant.now())||cents<100||cents>50000||count<10||count>120)throw bad("Invalid event. Use a future date, 10–120 seats, and a price between $1 and $500.");
  UUID id=UUID.randomUUID();db.update("INSERT INTO events VALUES (?,?,?,?,?,?,?,?)",id,title,category,venue,Timestamp.from(start),cents,count,description);
  db.update("INSERT INTO event_seats(event_id,seat_no) SELECT ?,generate_series(1,?)",id,count);return id;
 }
}
