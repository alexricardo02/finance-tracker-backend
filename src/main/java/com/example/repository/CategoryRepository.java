package com.example.repository;

import com.example.models.Category;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CategoryRepository extends JpaRepository<Category, Integer> {
    // fk() reads the user_id column itself. Going through the user would join only the active ones, which hides
    // the global categories and makes those of a deactivated user look global.
    @Query("SELECT c FROM Category c WHERE fk(c.user) = :userId OR fk(c.user) IS NULL")
    List<Category> findByUserUserIdOrUserIsNull(@Param("userId") Integer userId);

    @Query("SELECT c FROM Category c WHERE fk(c.user) IS NULL")
    List<Category> findByUserIsNull();
    
    @Modifying
    @Query("DELETE FROM Category c WHERE fk(c.user) = :userId")
    void deleteByUserUserId(@Param("userId") Integer userId);
}