package finalassignmentbackend.testutil;

import org.apache.ibatis.annotations.*;

@Mapper
public interface TransactionProbeMapper {
    @Insert("INSERT INTO quarkus_tx_probe(id,value_text) VALUES(#{id}, 'mybatis')")
    void insert(int id);
    @Select("SELECT CONNECTION_ID()") long connectionId();
}
