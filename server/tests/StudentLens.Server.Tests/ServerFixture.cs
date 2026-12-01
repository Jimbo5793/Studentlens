using System.Net.Http.Headers;
using System.Net.Http.Json;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc.Testing;
using StudentLens.Server.Contracts;
using Testcontainers.PostgreSql;

namespace StudentLens.Server.Tests;

/// <summary>
/// Starts a real PostgreSQL in Docker and the server against it, once for all tests.
/// Tests use their own group codes and usernames, so they don't get in each other's way.
/// </summary>
public class ServerFixture : IAsyncLifetime
{
    public const string AdminUsername = "admin";
    public const string AdminPassword = "admin-password-123";

    private readonly PostgreSqlContainer _db = new PostgreSqlBuilder("postgres:16-alpine").Build();
    private WebApplicationFactory<Program>? _factory;

    /// <summary>Login attempts allowed per minute; the rate-limit test uses its own server with a low limit.</summary>
    protected virtual int LoginsPerMinute => 1000;

    public async Task InitializeAsync()
    {
        await _db.StartAsync();
        _factory = new WebApplicationFactory<Program>().WithWebHostBuilder(b =>
        {
            b.UseSetting("ConnectionStrings:Default", _db.GetConnectionString());
            b.UseSetting("Database:AutoMigrate", "true");
            b.UseSetting("Jwt:Key", "test-signing-key-that-is-long-enough-1234567890");
            b.UseSetting("Admin:Username", AdminUsername);
            b.UseSetting("Admin:Password", AdminPassword);
            b.UseSetting("RateLimit:LoginsPerMinute", LoginsPerMinute.ToString());
        });
    }

    public async Task DisposeAsync()
    {
        if (_factory is not null) await _factory.DisposeAsync();
        await _db.DisposeAsync();
    }

    public HttpClient Anonymous() => _factory!.CreateClient();

    public async Task<HttpClient> LoggedIn(string username, string password)
    {
        var client = Anonymous();
        var response = await client.PostAsJsonAsync("/auth/login", new LoginRequest(username, password));
        response.EnsureSuccessStatusCode();
        var login = await response.Content.ReadFromJsonAsync<LoginResponse>();
        client.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", login!.Token);
        return client;
    }

    public Task<HttpClient> Admin() => LoggedIn(AdminUsername, AdminPassword);

    /// <summary>A new, non-admin teacher, logged in.</summary>
    public async Task<HttpClient> NewTeacher()
    {
        var username = "t" + Guid.NewGuid().ToString("N")[..10];
        var admin = await Admin();
        (await admin.PostAsJsonAsync("/teachers", new CreateTeacherRequest(username, "Teacher", "teacher-password-1", false)))
            .EnsureSuccessStatusCode();
        return await LoggedIn(username, "teacher-password-1");
    }
}

public class LowRateLimitFixture : ServerFixture
{
    protected override int LoginsPerMinute => 3;
}

/// <summary>Builds valid enrolments; tests change one field to test a rule.</summary>
public static class Make
{
    public const string Model = "mobilefacenet-v1";

    /// <summary>A unit-length template pointing along one axis.</summary>
    public static float[] Embedding(int axis = 0)
    {
        var e = new float[Rules.EmbeddingSize];
        e[axis] = 1f;
        return e;
    }

    public static string NewGroup() => "9" + Random.Shared.Next(100000, 999999) + "-" + Random.Shared.Next(1, 9);

    public static CreateStudentRequest Student(string group, string name = "Anna Smith", int? year = 2, bool staff = false) =>
        new(Guid.NewGuid(), name, group, year, staff, "GALLERY_PHOTO",
            [new TemplateDto("PHOTO", Model, Embedding(0)), new TemplateDto("PHOTO_MIRRORED", Model, Embedding(1))]);
}
