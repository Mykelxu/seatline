package dev.mykelxu.seatline;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class AdmissionLimiter {
 private final StringRedisTemplate redis;private final boolean enabled;
 private static final DefaultRedisScript<Long> SCRIPT=new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('PEXPIRE',KEYS[1],60000) end; return n",Long.class);
 public AdmissionLimiter(StringRedisTemplate redis,@Value("${seatline.rate-limit.enabled}") boolean enabled){this.redis=redis;this.enabled=enabled;}
 public void check(UUID session,String operation){
  if(!enabled)return;
  Long attempts;
  try{attempts=redis.execute(SCRIPT,List.of("seatline:rate:"+operation+":"+session));}
  catch(Exception error){throw BookingService.problem(HttpStatus.SERVICE_UNAVAILABLE,"Booking admission is temporarily unavailable. Please retry.");}
  if(attempts==null||attempts>30)throw BookingService.problem(HttpStatus.TOO_MANY_REQUESTS,"Too many booking requests. Please wait one minute.");
 }
}
