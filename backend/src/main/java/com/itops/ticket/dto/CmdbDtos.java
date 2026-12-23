package com.itops.ticket.dto;

/** CMDB 请求体 */
public final class CmdbDtos {

    private CmdbDtos() {
    }

    public record SaveRequest(String ciCode, String name, String ciType, Integer env, Integer status,
                              Long ownerId, Long deptId, String location, String ip, String spec, String description) {
    }

    public record RelationRequest(Long targetCiId, Integer relationType) {
    }

    public record LinkRequest(Long ciId, String bizType, Long bizId) {
    }
}
