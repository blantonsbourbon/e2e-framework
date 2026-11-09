using System;
using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;

// The application under test only: no automation server, bridge, or custom UIA provider.
internal static class Program
{
    [STAThread]
    public static int Main()
    {
        var app = new Application { ShutdownMode = ShutdownMode.OnMainWindowClose };
        return app.Run(new FixtureWindow(false));
    }
}

internal sealed class FixtureWindow : Window
{
    private readonly bool secondary;
    private readonly StackPanel body = new StackPanel { Margin = new Thickness(12) };
    private readonly TextBox customer;
    private readonly TextBox result;
    private TextBox? importPath;
    private TextBox? generation;
    private StackPanel? dynamicHost;
    private CheckBox? approved;
    private ComboBox? delivery;
    private Expander? details;
    private ScrollViewer? scroll;
    private TextBox? scrollStatus;
    private FixtureWindow? child;
    private int dynamicGeneration;

    public FixtureWindow(bool secondary)
    {
        this.secondary = secondary;
        Title = secondary ? "E2E Windows Fixture - Secondary" : "E2E Windows Fixture - Main";
        Width = 780;
        Height = 940;
        MinWidth = 640;
        MinHeight = 760;
        Identify(this, secondary ? "fixture.secondary" : "fixture.main", Title);
        Content = body;
        customer = Field("customerInput", "Customer", "", false);
        Button("saveButton", "Save", () => result.Text = "Saved:" + customer.Text);
        result = Field("result", "Business result", "Ready", true);
        Button("resetButton", "Reset", Reset);
        if (secondary)
        {
            Button("closeButton", "Close", Close);
            return;
        }
        Button("openSecondaryButton", "Open secondary", () =>
        {
            if (child == null)
            {
                child = new FixtureWindow(true) { Owner = this };
                child.Closed += (_, _) => child = null;
                child.Show();
            }
            else child.Activate();
            result.Text = "Secondary opened";
        });
        Button("applyLeft", "Apply", () => result.Text = "Applied:left");
        Button("applyRight", "Apply", () => result.Text = "Applied:right");
        importPath = Field("importFilePath", "Business data file", "", false);
        Button("importButton", "Import", Import);
        generation = Field("dynamicGeneration", "Dynamic generation", "0", true);
        dynamicHost = new StackPanel();
        body.Children.Add(dynamicHost);
        ReplaceDynamic(false);
        Button("replaceDynamicButton", "Replace dynamic input", () => ReplaceDynamic(true));

        var approvalStatus = Field("approvalState", "Approval state", "Unchecked", true);
        approved = Identify(new CheckBox { Content = "Approved", Margin = new Thickness(2) }, "approved", "Approved");
        approved.Checked += (_, _) => approvalStatus.Text = "Checked";
        approved.Unchecked += (_, _) => approvalStatus.Text = "Unchecked";
        body.Children.Add(approved);
        var deliveryStatus = Field("deliveryState", "Delivery state", "Standard", true);
        delivery = Identify(new ComboBox { Margin = new Thickness(2) }, "delivery", "Delivery");
        delivery.Items.Add(new ComboBoxItem { Content = "Standard" });
        delivery.Items.Add(new ComboBoxItem { Content = "Express" });
        delivery.SelectedIndex = 0;
        delivery.SelectionChanged += (_, _) => deliveryStatus.Text = ((ComboBoxItem)delivery.SelectedItem).Content.ToString()!;
        body.Children.Add(delivery);
        var expansionStatus = Field("expansionState", "Expansion state", "Collapsed", true);
        details = Identify(new Expander { Header = "Details", Content = new TextBlock { Text = "Expanded details" } }, "details", "Details");
        details.Expanded += (_, _) => expansionStatus.Text = "Expanded";
        details.Collapsed += (_, _) => expansionStatus.Text = "Collapsed";
        body.Children.Add(details);

        var scrollBody = new StackPanel();
        for (int i = 0; i < 15; i++) scrollBody.Children.Add(new TextBlock { Text = "Row " + i, Height = 28 });
        var bottom = Identify(new Button { Content = "Bottom", Height = 30 }, "bottomButton", "Bottom");
        bottom.Click += (_, _) => scrollStatus!.Text = "Bottom reached";
        scrollBody.Children.Add(bottom);
        scroll = Identify(new ScrollViewer { Height = 90, Content = scrollBody, VerticalScrollBarVisibility = ScrollBarVisibility.Visible }, "scrollArea", "Scrollable rows");
        scrollStatus = Field("scrollState", "Scroll state", "Top", true);
        scroll.ScrollChanged += (_, e) => scrollStatus.Text = e.VerticalOffset > 0 ? "Scrolled" : "Top";
        body.Children.Add(scroll);

        // Real UIA control-view nesting for bounded observation/depth cases.
        var leaf = Identify(new Button { Content = "Nested action" }, "nestedAction", "Nested action");
        leaf.Click += (_, _) => result.Text = "Nested applied";
        object nested = leaf;
        for (int i = 4; i >= 1; i--)
            nested = Identify(new GroupBox { Header = "Level " + i, Content = nested }, "nestedGroup" + i, "Level " + i);
        body.Children.Add((UIElement)nested);
    }

    private T Identify<T>(T control, string id, string name) where T : DependencyObject
    {
        AutomationProperties.SetAutomationId(control, secondary && !id.StartsWith("fixture.") ? "secondary." + id : id);
        AutomationProperties.SetName(control, name);
        return control;
    }
    private TextBox Field(string id, string name, string text, bool readOnly)
    {
        var field = Identify(new TextBox { Text = text, IsReadOnly = readOnly, Margin = new Thickness(2), MinHeight = 22 }, id, name);
        body.Children.Add(field);
        return field;
    }
    private void Button(string id, string name, Action action)
    {
        var button = Identify(new Button { Content = name, Margin = new Thickness(2), MinHeight = 22 }, id, name);
        button.Click += (_, _) => action();
        body.Children.Add(button);
    }
    private void ReplaceDynamic(bool increment)
    {
        if (increment) dynamicGeneration++;
        dynamicHost!.Children.Clear();
        dynamicHost.Children.Add(Identify(new TextBox { Text = "", MinHeight = 22 }, "dynamicInput", "Dynamic input"));
        generation!.Text = dynamicGeneration.ToString(System.Globalization.CultureInfo.InvariantCulture);
    }
    private void Reset()
    {
        child?.Close();
        customer.Text = "";
        if (!secondary)
        {
            importPath!.Text = "";
            dynamicGeneration = 0;
            ReplaceDynamic(false);
            approved!.IsChecked = false;
            delivery!.SelectedIndex = 0;
            details!.IsExpanded = false;
            scroll!.ScrollToTop();
            scrollStatus!.Text = "Top";
        }
        result.Text = "Ready";
    }
    private void Import()
    {
        try
        {
            using var json = JsonDocument.Parse(File.ReadAllText(importPath!.Text));
            if (json.RootElement.ValueKind != JsonValueKind.Object ||
                !json.RootElement.TryGetProperty("orderId", out var order) || order.ValueKind != JsonValueKind.String ||
                !json.RootElement.TryGetProperty("customer", out var name) || name.ValueKind != JsonValueKind.String ||
                string.IsNullOrWhiteSpace(order.GetString()) || string.IsNullOrWhiteSpace(name.GetString()))
            {
                result.Text = "Error:invalid-data";
                return;
            }
            result.Text = "Imported:" + order.GetString() + ":" + name.GetString();
        }
        catch (FileNotFoundException) { result.Text = "Error:file-not-found"; }
        catch (DirectoryNotFoundException) { result.Text = "Error:file-not-found"; }
        catch (JsonException) { result.Text = "Error:invalid-data"; }
        catch (ArgumentException) { result.Text = "Error:invalid-data"; }
        catch (IOException) { result.Text = "Error:file-unreadable"; }
        catch (UnauthorizedAccessException) { result.Text = "Error:file-unreadable"; }
    }
}
