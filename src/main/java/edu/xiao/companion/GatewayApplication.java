package edu.xiao.companion;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) { SpringApplication.run(GatewayApplication.class, args); }

    @Bean(destroyMethod = "shutdown")
    RedissonClient redisson(@Value("${companion.redis-address}") String address) {
        Config config = new Config();
        config.useSingleServer().setAddress(address);
        return Redisson.create(config);
    }
}

@TableName("companion_conversation")
class ConversationRecord {
    @TableId public String id;
    public String studentId;
    public String activeGenerationId;
    public Long version;
    public String getId() { return id; }
    public String getStudentId() { return studentId; }
    public String getActiveGenerationId() { return activeGenerationId; }
    public Long getVersion() { return version; }
}

@Mapper
interface ConversationMapper extends BaseMapper<ConversationRecord> {}

/** Internal coordination endpoint; callers must authenticate at the school gateway. */
@RestController
@RequestMapping("/internal/conversations")
class ConversationController {
    private final ConversationMapper mapper;
    private final RedissonClient redisson;
    private final String internalToken;

    ConversationController(ConversationMapper mapper, RedissonClient redisson,
                           @Value("${companion.internal-token}") String internalToken) {
        this.mapper = mapper;
        this.redisson = redisson;
        this.internalToken = internalToken;
    }

    private void authorize(String supplied) {
        if (internalToken.isBlank() || supplied == null || !MessageDigest.isEqual(
                internalToken.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    record CreateRequest(String studentId) {}
    record LeaseRequest(String studentId, String generationId) {}

    @PostMapping
    ConversationRecord create(@RequestHeader(value="X-Service-Token",required=false) String token,
                              @RequestBody CreateRequest request) {
        authorize(token);
        if (request.studentId() == null || !request.studentId().matches("[A-Za-z0-9_-]{1,64}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        ConversationRecord record = new ConversationRecord();
        record.id = UUID.randomUUID().toString();
        record.studentId = request.studentId();
        record.version = 0L;
        mapper.insert(record);
        return record;
    }

    @PostMapping("/{id}/begin")
    ConversationRecord begin(@RequestHeader(value="X-Service-Token",required=false) String token,
                             @PathVariable String id, @RequestBody LeaseRequest request) throws InterruptedException {
        authorize(token);
        if (request.generationId() == null || !request.generationId().matches("[0-9a-f-]{36}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return change(id, request, true);
    }

    @PostMapping("/{id}/finish")
    ConversationRecord finish(@RequestHeader(value="X-Service-Token",required=false) String token,
                              @PathVariable String id, @RequestBody LeaseRequest request) throws InterruptedException {
        authorize(token);
        return change(id, request, false);
    }

    private ConversationRecord change(String id, LeaseRequest request, boolean begin) throws InterruptedException {
        RLock lock = redisson.getLock("companion:conversation:" + id);
        if (!lock.tryLock(2, 30, TimeUnit.SECONDS))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "conversation busy");
        try {
            ConversationRecord record = mapper.selectById(id);
            if (record == null || !record.studentId.equals(request.studentId()))
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            if (begin && record.activeGenerationId != null)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "generation active");
            if (!begin && !request.generationId().equals(record.activeGenerationId))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "stale generation");
            String next = begin ? request.generationId() : null;
            int changed = mapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ConversationRecord>()
                .eq(ConversationRecord::getId, id).eq(ConversationRecord::getVersion, record.version)
                .set(ConversationRecord::getActiveGenerationId, next)
                .set(ConversationRecord::getVersion, record.version + 1));
            if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "version changed");
            return mapper.selectById(id);
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }
}
