package club.happycupcake.commerce.common

import com.fasterxml.uuid.Generators
import com.fasterxml.uuid.impl.TimeBasedEpochGenerator
import com.fasterxml.uuid.impl.TimeBasedEpochRandomGenerator
import java.util.UUID

/**
 * 서버가 만드는 모든 UUID. RFC 9562 버전 7이다. 앞 48비트가 만든 시각(Unix 밀리초)이라 시각 순서대로 커진다.
 * JUG(`java-uuid-generator`) 생성기를 용도마다 하나씩만 만들어 함께 쓴다. 둘 다 스레드 안전하고, 난수는 JDK `SecureRandom`이다.
 */
object UuidV7 {

    /** 같은 밀리초 안에서는 난수 부분을 1씩 올린다. 이 JVM이 만든 id는 줄지 않는다. 내부 `synchronized`로 스레드 안전하다. */
    private val ids: TimeBasedEpochGenerator = Generators.timeBasedEpochGenerator()

    /** 부를 때마다 난수 74비트를 새로 뽑는다. 내부 `ReentrantLock`으로 스레드 안전하다. */
    private val unguessables: TimeBasedEpochRandomGenerator = Generators.timeBasedEpochRandomGenerator()

    /**
     * 엔티티 id. 같은 밀리초에 만든 값은 앞의 값에서 1 큰 값이라 추측할 수 있다. 시계가 뒤로 가거나 서버가 여러 대면 순서는 보장되지 않는다.
     * 순서가 중요한 곳은 시각 열로 먼저 정렬하고 id는 동점만 가른다.
     */
    fun generate(): UUID = ids.generate()

    /**
     * 다른 값에서 추측할 수 없어야 하는 UUID(토스 customerKey). [generate]는 같은 밀리초에 만든 엔티티 id에서 1 큰 값이 되어 공개된 id로
     * 짐작할 수 있으므로 쓰지 않는다.
     */
    fun generateUnguessable(): UUID = unguessables.generate()
}
