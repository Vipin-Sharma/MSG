package com.jfeatures.msg.controller;

import static com.jfeatures.msg.codegen.MicroServiceGenerator.getSql;

import com.jfeatures.msg.codegen.constants.ProjectConstants;
import com.jfeatures.msg.codegen.dbmetadata.ColumnMetadata;
import com.jfeatures.msg.codegen.dbmetadata.SqlMetadata;
import java.sql.SQLException;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping(path = "/codegen")
public class CodeGenController {


    private final SqlMetadata sqlMetadata;

    public CodeGenController(SqlMetadata sqlMetadata) {
        this.sqlMetadata = sqlMetadata;
    }

    @GetMapping(
            value = "/hello",
            produces = ProjectConstants.APPLICATION_JSON
    )
    public List<ColumnMetadata> selectColumnMetadata() {
        try {
            String sql = getSql("sample_plain_sql_without_parameters.sql");
            List<ColumnMetadata> sqlColumnTypes = sqlMetadata.getColumnMetadata(sql);
            sqlColumnTypes.forEach(type -> log.info("{}", type));
            return sqlColumnTypes;
        } catch (IllegalArgumentException | org.springframework.dao.DataAccessException e) {
            log.error("Error getting column metadata", e);
            throw new IllegalStateException("Failed to get column metadata", e);
        }
    }

    public List<ColumnMetadata> selectColumnMetadata(String sql) throws SQLException {
        return sqlMetadata.readSelectColumnMetadata(sql);
    }

}
