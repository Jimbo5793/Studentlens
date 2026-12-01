using Microsoft.EntityFrameworkCore;

namespace StudentLens.Server.Data;

public class AppDbContext(DbContextOptions<AppDbContext> options) : DbContext(options)
{
    public DbSet<Teacher> Teachers => Set<Teacher>();
    public DbSet<AuthToken> AuthTokens => Set<AuthToken>();
    public DbSet<Group> Groups => Set<Group>();
    public DbSet<Student> Students => Set<Student>();
    public DbSet<FaceTemplate> FaceTemplates => Set<FaceTemplate>();
    public DbSet<DownloadLogEntry> DownloadLog => Set<DownloadLogEntry>();

    protected override void OnModelCreating(ModelBuilder b)
    {
        b.Entity<Teacher>(e =>
        {
            e.ToTable("teachers");
            e.Property(t => t.Username).HasMaxLength(64);
            e.Property(t => t.DisplayName).HasMaxLength(100);
            e.HasIndex(t => t.Username).IsUnique();
            e.Property(t => t.CreatedAt).HasDefaultValueSql("now()");
        });

        b.Entity<AuthToken>(e =>
        {
            e.ToTable("auth_tokens");
            e.HasIndex(t => t.Jti).IsUnique();
            e.HasOne(t => t.Teacher).WithMany().HasForeignKey(t => t.TeacherId).OnDelete(DeleteBehavior.Cascade);
            e.Property(t => t.CreatedAt).HasDefaultValueSql("now()");
        });

        b.Entity<Group>(e =>
        {
            e.ToTable("groups");
            e.Property(g => g.Code).HasMaxLength(32);
            e.HasIndex(g => g.Code).IsUnique();
            e.Property(g => g.CreatedAt).HasDefaultValueSql("now()");
        });

        b.Entity<Student>(e =>
        {
            e.ToTable("students", t =>
            {
                // Staff have no year; students have a year from 1 to 5
                t.HasCheckConstraint("ck_students_year",
                    "(is_staff AND year IS NULL) OR (NOT is_staff AND year BETWEEN 1 AND 5)");
            });
            e.Property(s => s.Id).ValueGeneratedNever();
            e.Property(s => s.Name).HasMaxLength(100);
            e.Property(s => s.Source).HasMaxLength(32);
            e.HasOne(s => s.Group).WithMany(g => g.Students).HasForeignKey(s => s.GroupId).OnDelete(DeleteBehavior.Restrict);
            e.HasOne<Teacher>().WithMany().HasForeignKey(s => s.CreatedByTeacherId).OnDelete(DeleteBehavior.Restrict);
            e.Property(s => s.CreatedAt).HasDefaultValueSql("now()");
        });

        b.Entity<FaceTemplate>(e =>
        {
            e.ToTable("face_templates");
            e.Property(t => t.Pose).HasMaxLength(32);
            e.Property(t => t.Model).HasMaxLength(64);
            e.HasOne<Student>().WithMany(s => s.Templates).HasForeignKey(t => t.StudentId).OnDelete(DeleteBehavior.Cascade);
            e.Property(t => t.CreatedAt).HasDefaultValueSql("now()");
        });

        b.Entity<DownloadLogEntry>(e =>
        {
            e.ToTable("download_log");
            e.Property(d => d.Scope).HasMaxLength(2000);
            e.HasOne<Teacher>().WithMany().HasForeignKey(d => d.TeacherId).OnDelete(DeleteBehavior.Cascade);
        });

        // snake_case column names (created_at, not CreatedAt), as is usual in PostgreSQL
        foreach (var entity in b.Model.GetEntityTypes())
        foreach (var property in entity.GetProperties())
            property.SetColumnName(ToSnakeCase(property.Name));
    }

    private static string ToSnakeCase(string name) =>
        string.Concat(name.Select((c, i) => i > 0 && char.IsUpper(c) ? "_" + char.ToLowerInvariant(c) : char.ToLowerInvariant(c).ToString()));
}
