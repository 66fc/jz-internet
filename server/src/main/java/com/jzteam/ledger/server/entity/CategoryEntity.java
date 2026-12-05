package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

/**
 * 自定义分类。内置分类不进库（客户端写死），只有用户新增的分类需要跨设备同步。
 * 唯一键是 (user_id, type, name)：重命名等价于「旧名打墓碑 + 新名新增」。
 */
@Entity
@Table(name = "category", indexes = {
        @Index(name = "idx_cat_user_type_name", columnList = "user_id,type,name", unique = true),
        @Index(name = "idx_cat_user_updated", columnList = "user_id,updated_at")
})
public class CategoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    private int type;

    @Column(nullable = false, length = 20)
    private String name;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    @Column(nullable = false)
    private boolean deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public int getType() {
        return type;
    }

    public void setType(int type) {
        this.type = type;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public void setDeleted(boolean deleted) {
        this.deleted = deleted;
    }
}
