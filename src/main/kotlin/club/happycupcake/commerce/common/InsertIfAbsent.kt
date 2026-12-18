package club.happycupcake.commerce.common

import javax.sql.DataSource
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.stereotype.Component

/**
 * 유일 제약이 있는 행을 없을 때만 넣는다. 넣었으면 true, 이미 있으면 false다. PostgreSQL과 MySQL에서 같게 동작한다.
 * 같은 키를 다른 트랜잭션이 아직 커밋하지 않았으면 그 트랜잭션이 끝날 때까지 기다린 뒤 결과가 정해진다.
 * 부르는 쪽 트랜잭션의 커넥션에 savepoint를 걸고 넣는다. PostgreSQL은 실패한 문장 하나로 트랜잭션 전체를 중단하기 때문이다.
 * (JpaTransactionManager의 NESTED는 기본으로 꺼져 있고, 켜면 JPA 코드에도 열려 여기서만 JDBC로 건다.)
 * insert는 JdbcClient로 쓴다. 중복 키를 DB와 상관없이 [DuplicateKeyException]으로 바꿔 준다.
 */
@Component
class InsertIfAbsent(private val dataSource: DataSource) {

    operator fun invoke(insert: () -> Unit): Boolean {
        val connection = DataSourceUtils.getConnection(dataSource)
        try {
            val savepoint = connection.setSavepoint()
            try {
                insert()
            } catch (_: DuplicateKeyException) {
                connection.rollback(savepoint)
                return false
            }
            connection.releaseSavepoint(savepoint)
            return true
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource)
        }
    }
}
