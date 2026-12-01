using System.Net;
using System.Net.Http.Json;
using StudentLens.Server.Contracts;

namespace StudentLens.Server.Tests;

public class StudentTests(ServerFixture server) : IClassFixture<ServerFixture>
{
    private static async Task<HttpStatusCode> Enrol(HttpClient client, CreateStudentRequest r) =>
        (await client.PostAsJsonAsync("/students", r)).StatusCode;

    private static Task<HttpResponseMessage> Download(HttpClient client, params string[] groups) =>
        client.GetAsync("/students?" + string.Join("&", groups.Select(g => "group=" + Uri.EscapeDataString(g))));

    [Fact]
    public async Task EnrollingCreatesTheGroup()
    {
        var client = await server.NewTeacher();
        var group = Make.NewGroup();
        Assert.Equal(HttpStatusCode.Created, await Enrol(client, Make.Student(group, "Anna")));
        Assert.Equal(HttpStatusCode.Created, await Enrol(client, Make.Student(group, "Ben")));

        var groups = await client.GetFromJsonAsync<List<GroupDto>>("/groups");
        Assert.Equal(2, groups!.Single(g => g.Code == group).StudentCount);
    }

    [Theory]
    [InlineData("9723005(a)")]
    [InlineData("9723005-1")]
    [InlineData("IT-21")]
    public async Task GroupCodesWithLettersHyphensAndBracketsWork(string code)
    {
        var client = await server.NewTeacher();
        var group = code + Random.Shared.Next(1000); // unique per run
        Assert.Equal(HttpStatusCode.Created, await Enrol(client, Make.Student(group)));
        var download = await (await Download(client, group)).Content.ReadFromJsonAsync<DownloadResponse>();
        Assert.Equal(group, download!.Students.Single().Group);
    }

    [Fact]
    public async Task StaffHaveNoYear()
    {
        var client = await server.NewTeacher();
        var group = Make.NewGroup();
        Assert.Equal(HttpStatusCode.Created, await Enrol(client, Make.Student(group, "Prof. Denis", year: null, staff: true)));
        Assert.Equal(HttpStatusCode.BadRequest, await Enrol(client, Make.Student(group, "Prof. X", year: 3, staff: true)));

        var staff = (await (await Download(client, group)).Content.ReadFromJsonAsync<DownloadResponse>())!.Students.Single();
        Assert.True(staff.IsStaff);
        Assert.Null(staff.Year);
    }

    [Theory]
    [InlineData(0)]
    [InlineData(6)]
    [InlineData(null)]
    public async Task StudentsNeedAYearFromOneToFive(int? year)
    {
        var client = await server.NewTeacher();
        Assert.Equal(HttpStatusCode.BadRequest, await Enrol(client, Make.Student(Make.NewGroup(), year: year)));
    }

    [Theory]
    [InlineData("")]
    [InlineData("97 23")]
    [InlineData("9723/5")]
    [InlineData("9723005_1")]
    public async Task BadGroupCodesAreRefused(string code)
    {
        var client = await server.NewTeacher();
        Assert.Equal(HttpStatusCode.BadRequest, await Enrol(client, Make.Student(code)));
    }

    [Fact]
    public async Task BadTemplatesAreRefused()
    {
        var client = await server.NewTeacher();
        var good = Make.Student(Make.NewGroup());
        var notNormalised = Make.Embedding();
        notNormalised[0] = 3f;

        var bad = new List<TemplateDto>[]
        {
            [],
            [new("PHOTO", Make.Model, new float[64])],          // wrong size
            [new("PHOTO", Make.Model, notNormalised)],          // not a real template
            [new("LEARNED", Make.Model, Make.Embedding())],     // learned templates stay on the phone
            [new("PHOTO", "", Make.Embedding())],               // model must be named
        };
        foreach (var templates in bad)
            Assert.Equal(HttpStatusCode.BadRequest, await Enrol(client, good with { Id = Guid.NewGuid(), Templates = templates }));
    }

    [Fact]
    public async Task SameNameInTheSameGroupIsRefused()
    {
        var client = await server.NewTeacher();
        var group = Make.NewGroup();
        Assert.Equal(HttpStatusCode.Created, await Enrol(client, Make.Student(group, "Jim O'Brien")));
        Assert.Equal(HttpStatusCode.Conflict, await Enrol(client, Make.Student(group, "  jim   o'brien ")));
        // Two people may share a name in different groups
        Assert.Equal(HttpStatusCode.Created, await Enrol(client, Make.Student(Make.NewGroup(), "Jim O'Brien")));
    }

    [Fact]
    public async Task SameIdTwiceIsRefused()
    {
        var client = await server.NewTeacher();
        var anna = Make.Student(Make.NewGroup(), "Anna");
        Assert.Equal(HttpStatusCode.Created, await Enrol(client, anna));
        Assert.Equal(HttpStatusCode.Conflict, await Enrol(client, anna with { Name = "Other", Group = Make.NewGroup() }));
    }

    [Fact]
    public async Task DownloadByGroupReturnsOnlyThoseGroupsWithTemplates()
    {
        var client = await server.NewTeacher();
        var (a, b, c) = (Make.NewGroup(), Make.NewGroup(), Make.NewGroup());
        await Enrol(client, Make.Student(a, "In A"));
        await Enrol(client, Make.Student(b, "In B"));
        await Enrol(client, Make.Student(c, "In C"));

        var response = await Download(client, a, b);
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        var download = await response.Content.ReadFromJsonAsync<DownloadResponse>();
        Assert.Equal(["In A", "In B"], download!.Students.Select(s => s.Name).Order());
        Assert.Equal(2, download.Groups.Count);

        var templates = download.Students[0].Templates;
        Assert.Equal(2, templates.Count);
        Assert.Equal(Make.Model, templates[0].Model);
        Assert.Equal(Make.Embedding(0), templates[0].Embedding);
    }

    [Fact]
    public async Task DownloadEverything()
    {
        var client = await server.NewTeacher();
        var group = Make.NewGroup();
        await Enrol(client, Make.Student(group, "Everyone Test"));
        var download = await client.GetFromJsonAsync<DownloadResponse>("/students?all=true");
        Assert.Contains(download!.Students, s => s.Group == group);
        Assert.Contains(download.Groups, g => g.Code == group);
    }

    [Fact]
    public async Task DownloadNeedsGroupsThatExist()
    {
        var client = await server.NewTeacher();
        Assert.Equal(HttpStatusCode.BadRequest, (await client.GetAsync("/students")).StatusCode);
        Assert.Equal(HttpStatusCode.NotFound, (await Download(client, "0000000-no-such")).StatusCode);
    }

    [Fact]
    public async Task OnlyTheEnrollingTeacherOrAnAdminMayDelete()
    {
        var owner = await server.NewTeacher();
        var other = await server.NewTeacher();
        var admin = await server.Admin();
        var group = Make.NewGroup();
        var anna = Make.Student(group, "Anna");
        var ben = Make.Student(group, "Ben");
        await Enrol(owner, anna);
        await Enrol(owner, ben);

        Assert.Equal(HttpStatusCode.Forbidden, (await other.DeleteAsync($"/students/{anna.Id}")).StatusCode);
        Assert.Equal(HttpStatusCode.NoContent, (await owner.DeleteAsync($"/students/{anna.Id}")).StatusCode);
        Assert.Equal(HttpStatusCode.NoContent, (await admin.DeleteAsync($"/students/{ben.Id}")).StatusCode);
        Assert.Equal(HttpStatusCode.NotFound, (await owner.DeleteAsync($"/students/{ben.Id}")).StatusCode);
    }

    [Fact]
    public async Task ChangesMoveTheGroupsUpdatedTime()
    {
        var client = await server.NewTeacher();
        var group = Make.NewGroup();
        var anna = Make.Student(group, "Anna");
        await Enrol(client, anna);
        var before = (await client.GetFromJsonAsync<List<GroupDto>>("/groups"))!.Single(g => g.Code == group).UpdatedAt;

        await client.DeleteAsync($"/students/{anna.Id}");
        var after = (await client.GetFromJsonAsync<List<GroupDto>>("/groups"))!.Single(g => g.Code == group);
        Assert.True(after.UpdatedAt > before);
        Assert.Equal(0, after.StudentCount);
    }
}
