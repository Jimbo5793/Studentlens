using System.Net;
using System.Net.Http.Json;
using StudentLens.Server.Contracts;

namespace StudentLens.Server.Tests;

public class AuthTests(ServerFixture server) : IClassFixture<ServerFixture>
{
    [Fact]
    public async Task HealthNeedsNoLogin()
    {
        var response = await server.Anonymous().GetAsync("/health");
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
    }

    [Fact]
    public async Task EverythingElseNeedsALogin()
    {
        var client = server.Anonymous();
        Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/groups")).StatusCode);
        Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/students?all=true")).StatusCode);
        Assert.Equal(HttpStatusCode.Unauthorized, (await client.PostAsJsonAsync("/students", Make.Student("1"))).StatusCode);
    }

    [Fact]
    public async Task LoginReturnsATokenThatWorks()
    {
        var response = await server.Anonymous().PostAsJsonAsync("/auth/login",
            new LoginRequest(" ADMIN ", ServerFixture.AdminPassword)); // username is not case-sensitive
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        var login = await response.Content.ReadFromJsonAsync<LoginResponse>();
        Assert.True(login!.Teacher.IsAdmin);
        Assert.True(login.ExpiresAt > DateTime.UtcNow.AddDays(29)); // lasts through a whole term of lectures

        var client = await server.Admin();
        var me = await client.GetFromJsonAsync<TeacherDto>("/auth/me");
        Assert.Equal("admin", me!.Username);
    }

    [Theory]
    [InlineData("admin", "wrong-password")]
    [InlineData("nobody", "admin-password-123")]
    public async Task WrongUsernameOrPasswordIsRefused(string username, string password)
    {
        var response = await server.Anonymous().PostAsJsonAsync("/auth/login", new LoginRequest(username, password));
        Assert.Equal(HttpStatusCode.Unauthorized, response.StatusCode);
    }

    [Fact]
    public async Task MissingFieldsAreNamed()
    {
        var response = await server.Anonymous().PostAsJsonAsync("/auth/login", new LoginRequest("", null));
        Assert.Equal(HttpStatusCode.BadRequest, response.StatusCode);
        var body = await response.Content.ReadAsStringAsync();
        Assert.Contains("username", body);
        Assert.Contains("password", body);
    }

    [Fact]
    public async Task LogoutCancelsTheTokenAtOnce()
    {
        var client = await server.NewTeacher();
        Assert.Equal(HttpStatusCode.OK, (await client.GetAsync("/groups")).StatusCode);
        Assert.Equal(HttpStatusCode.NoContent, (await client.PostAsync("/auth/logout", null)).StatusCode);
        Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/groups")).StatusCode);
    }

    [Fact]
    public async Task AFakeTokenIsRefused()
    {
        var client = server.Anonymous();
        client.DefaultRequestHeaders.Authorization = new("Bearer", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl");
        Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/groups")).StatusCode);
    }

    [Fact]
    public async Task OnlyAdminsCreateTeachers()
    {
        var teacher = await server.NewTeacher();
        var response = await teacher.PostAsJsonAsync("/teachers", new CreateTeacherRequest("someone", "Someone", "long-enough-pw", false));
        Assert.Equal(HttpStatusCode.Forbidden, response.StatusCode);
        Assert.Equal(HttpStatusCode.Forbidden, (await teacher.GetAsync("/teachers")).StatusCode);
    }

    [Fact]
    public async Task TeacherAccountsAreChecked()
    {
        var admin = await server.Admin();
        var weak = await admin.PostAsJsonAsync("/teachers", new CreateTeacherRequest("denis", "Denis", "short", false));
        Assert.Equal(HttpStatusCode.BadRequest, weak.StatusCode);
        var badName = await admin.PostAsJsonAsync("/teachers", new CreateTeacherRequest("De nis!", "Denis", "long-enough-pw", false));
        Assert.Equal(HttpStatusCode.BadRequest, badName.StatusCode);

        var username = "denis" + Random.Shared.Next(100000);
        Assert.Equal(HttpStatusCode.Created,
            (await admin.PostAsJsonAsync("/teachers", new CreateTeacherRequest(username, "Denis", "long-enough-pw", false))).StatusCode);
        Assert.Equal(HttpStatusCode.Conflict,
            (await admin.PostAsJsonAsync("/teachers", new CreateTeacherRequest(username, "Denis 2", "long-enough-pw", false))).StatusCode);
    }
}

public class RateLimitTests(LowRateLimitFixture server) : IClassFixture<LowRateLimitFixture>
{
    [Fact]
    public async Task RepeatedLoginAttemptsAreSlowedDown()
    {
        var client = server.Anonymous();
        for (var i = 0; i < 3; i++)
            Assert.Equal(HttpStatusCode.Unauthorized,
                (await client.PostAsJsonAsync("/auth/login", new LoginRequest("admin", "guess" + i))).StatusCode);
        var blocked = await client.PostAsJsonAsync("/auth/login", new LoginRequest("admin", ServerFixture.AdminPassword));
        Assert.Equal(HttpStatusCode.TooManyRequests, blocked.StatusCode);
    }

    [Fact]
    public async Task EachVisitorBehindTheTunnelHasTheirOwnLimit()
    {
        async Task<HttpStatusCode> Attempt(string forwardedFor)
        {
            var request = new HttpRequestMessage(HttpMethod.Post, "/auth/login")
            {
                Content = JsonContent.Create(new LoginRequest("admin", "wrong")),
            };
            request.Headers.Add("X-Forwarded-For", forwardedFor);
            return (await server.Anonymous().SendAsync(request)).StatusCode;
        }

        for (var i = 0; i < 3; i++) await Attempt("203.0.113.1");
        Assert.Equal(HttpStatusCode.TooManyRequests, await Attempt("203.0.113.1"));
        Assert.Equal(HttpStatusCode.Unauthorized, await Attempt("203.0.113.2"));
        // A made-up address in front doesn't help: the tunnel's (last) entry counts
        Assert.Equal(HttpStatusCode.TooManyRequests, await Attempt("198.51.100.7, 203.0.113.1"));
    }
}
